package com.galeno.facturacion;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.galeno.facturacion.SiigoCliente.Comprobante;
import com.galeno.facturacion.SiigoCliente.FormaPago;
import com.galeno.facturacion.SiigoCliente.GrupoInventario;
import com.galeno.facturacion.SiigoCliente.SiigoException;
import com.galeno.facturacion.SiigoCliente.Token;
import com.galeno.facturacion.SiigoCliente.Vendedor;
import com.galeno.facturacion.SiigoConexion.Elegida;
import com.galeno.modulos.Modulo;
import com.galeno.modulos.ModulosService;
import com.galeno.shared.security.AuthUser;
import com.galeno.shared.security.CifradoSecretos;
import com.galeno.shared.tenancy.TenantContext;
import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

/**
 * La conexión del consultorio con su cuenta de Siigo Nube (docs/diseno-rips.md, Fase 4): credenciales, token y lo que
 * lleva cada factura. Exige el módulo de RIPS.
 *
 * <p>Sin {@code @Transactional} a propósito: Siigo puede tardar hasta 120 s y no se retiene una conexión a la base
 * mientras tanto. Cada guardado es su propia transacción (la del repositorio).
 */
@Service
public class SiigoService {

    private static final Logger log = LoggerFactory.getLogger(SiigoService.class);

    private final SiigoConexionRepository conexiones;
    private final SiigoCliente siigo;
    private final CifradoSecretos cifrado;
    private final ModulosService modulos;

    SiigoService(SiigoConexionRepository conexiones, SiigoCliente siigo, CifradoSecretos cifrado, ModulosService modulos) {
        this.conexiones = conexiones;
        this.siigo = siigo;
        this.cifrado = cifrado;
        this.modulos = modulos;
    }

    public ConexionSiigo ver() {
        modulos.exigir(Modulo.RIPS);
        return vista(conexiones.findFirstBy().orElse(null));
    }

    /** Guarda las credenciales solo si Siigo las acepta. Con otro usuario, se elige todo de nuevo. */
    public ConexionSiigo conectar(String usuario, String clave) {
        modulos.exigir(Modulo.RIPS);
        if (!cifrado.disponible()) {
            throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE,
                    "Galenum aún no tiene configurado el cifrado de credenciales. Escriba a soporte.");
        }
        String u = usuario.trim();
        Token token = llamar(() -> siigo.autenticar(u, clave));
        String contexto = TenantContext.get().toString();
        SiigoConexion c = conexiones.findFirstBy().orElse(null);
        if (c == null) {
            c = new SiigoConexion(u, cifrado.cifrar(clave, contexto));
        } else {
            if (!c.getUsuario().equalsIgnoreCase(u)) {
                c.preferencias(null, null, null, null);
            }
            c.credenciales(u, cifrado.cifrar(clave, contexto));
        }
        c.token(cifrado.cifrar(token.autorizacion(), contexto), token.vence());
        c = conexiones.saveAndFlush(c);
        log.info("Siigo: {} conectó la cuenta del consultorio {}", AuthUser.current().id(), contexto);
        return vista(c);
    }

    /** Pide un token nuevo con las credenciales guardadas. Si Siigo las rechaza, queda el error a la vista. */
    public ConexionSiigo probar() {
        modulos.exigir(Modulo.RIPS);
        renovar(exigirConexion());
        return vista(conexiones.findFirstBy().orElseThrow());
    }

    /** Tipos de factura de venta, vendedores, formas de pago y grupos de inventario de la cuenta de Siigo, para elegir. */
    public CatalogosSiigo catalogos() {
        modulos.exigir(Modulo.RIPS);
        SiigoConexion c = exigirConexion();
        List<Comprobante> comprobantes = conToken(c, siigo::comprobantes);
        List<Vendedor> vendedores = conToken(c, siigo::vendedores);
        List<FormaPago> formas = conToken(c, siigo::formasPago);
        List<GrupoInventario> grupos = conToken(c, siigo::gruposInventario);
        return new CatalogosSiigo(
                comprobantes.stream().filter(Comprobante::activo)
                        .sorted(Comparator.comparing(Comprobante::electronico).reversed())
                        .map(x -> new ComprobanteSiigo(x.id(), x.codigo(), x.nombre(), x.prefijo(), x.electronico())).toList(),
                vendedores.stream().filter(Vendedor::activo)
                        .map(x -> new VendedorSiigo(x.id(), x.nombre(), x.correo())).toList(),
                formas.stream().filter(FormaPago::activo)
                        .map(x -> new FormaPagoSiigo(x.id(), x.nombre(), x.tipo())).toList(),
                grupos.stream().filter(GrupoInventario::activo)
                        .map(x -> new Elegido(x.id(), x.nombre())).toList());
    }

    /** Elige lo que lleva cada factura. Se valida contra la cuenta de Siigo: el comprobante debe ser electrónico. */
    public ConexionSiigo preferencias(long comprobanteId, long vendedorId, long formaPagoId, long grupoInventarioId) {
        CatalogosSiigo cat = catalogos();
        ComprobanteSiigo comprobante = cat.comprobantes().stream().filter(x -> x.id() == comprobanteId).findFirst()
                .orElseThrow(() -> ApiProblem.badRequest("Ese tipo de factura no existe o no está activo en Siigo"));
        if (!comprobante.electronico()) {
            throw ApiProblem.badRequest("El tipo de factura \"" + comprobante.nombre()
                    + "\" no es electrónico en Siigo: elija el de factura electrónica del sector salud");
        }
        VendedorSiigo vendedor = cat.vendedores().stream().filter(x -> x.id() == vendedorId).findFirst()
                .orElseThrow(() -> ApiProblem.badRequest("Ese vendedor no existe o no está activo en Siigo"));
        FormaPagoSiigo forma = cat.formasPago().stream().filter(x -> x.id() == formaPagoId).findFirst()
                .orElseThrow(() -> ApiProblem.badRequest("Esa forma de pago no existe o no está activa en Siigo"));
        Elegido grupo = cat.gruposInventario().stream().filter(x -> x.id() == grupoInventarioId).findFirst()
                .orElseThrow(() -> ApiProblem.badRequest("Ese grupo de inventario no existe o no está activo en Siigo"));
        SiigoConexion c = exigirConexion();
        c.preferencias(new Elegida(comprobante.id(), comprobante.nombre()), new Elegida(vendedor.id(), vendedor.nombre()),
                new Elegida(forma.id(), forma.nombre()), new Elegida(grupo.id(), grupo.nombre()));
        return vista(conexiones.saveAndFlush(c));
    }

    /** Borra la conexión (y con ella la clave cifrada). Las facturas ya emitidas siguen en Siigo. */
    public void desconectar() {
        modulos.exigir(Modulo.RIPS);
        conexiones.findFirstBy().ifPresent(c -> {
            conexiones.delete(c);
            log.info("Siigo: {} desconectó la cuenta del consultorio {}", AuthUser.current().id(), contexto(c));
        });
    }

    /** La conexión del consultorio actual, si está lista para facturar. */
    Optional<SiigoConexion> lista() {
        return conexiones.findFirstBy().filter(SiigoConexion::lista);
    }

    /** Llama a Siigo con el token vigente; si Siigo lo rechaza (401), pide otro una vez y reintenta. */
    <T> T conToken(SiigoConexion c, Function<String, T> llamada) {
        return conTokenSinTraducir(c, llamada, true);
    }

    /**
     * Como {@link #conToken} pero deja pasar el {@link SiigoException} (para el envío en segundo plano, que decide si
     * reintentar). Un 401 después de renovar el token sí se traduce: las credenciales ya no sirven.
     */
    <T> T conTokenCrudo(SiigoConexion c, Function<String, T> llamada) {
        return conTokenSinTraducir(c, llamada, false);
    }

    private <T> T conTokenSinTraducir(SiigoConexion c, Function<String, T> llamada, boolean traducir) {
        String autorizacion = tokenVigente(c);
        try {
            return llamada.apply(autorizacion);
        } catch (SiigoException e) {
            if (!e.accesoRechazado()) {
                throw traducir ? problema(e) : e;
            }
        }
        String nuevo = renovar(c);
        try {
            return llamada.apply(nuevo);
        } catch (SiigoException e) {
            throw traducir || e.accesoRechazado() ? problema(e) : e;
        }
    }

    private String tokenVigente(SiigoConexion c) {
        if (c.getTokenCifrado() != null && c.getTokenVence() != null && c.getTokenVence().isAfter(Instant.now())) {
            try {
                return cifrado.descifrar(c.getTokenCifrado(), contexto(c));
            } catch (IllegalStateException e) {
                log.warn("Siigo: no se pudo descifrar el token guardado del consultorio {}; se pide otro", contexto(c));
            }
        }
        return renovar(c);
    }

    /** Token nuevo con la clave guardada; lo guarda cifrado. */
    private String renovar(SiigoConexion c) {
        String clave;
        try {
            clave = cifrado.descifrar(c.getClaveCifrada(), contexto(c));
        } catch (IllegalStateException e) {
            throw ApiProblem.conflict("La clave guardada de Siigo ya no se puede leer: escríbala de nuevo");
        }
        Token token;
        try {
            token = siigo.autenticar(c.getUsuario(), clave);
        } catch (SiigoException e) {
            c.olvidarToken();
            c.error(e.getMessage());
            conexiones.saveAndFlush(c);
            throw problema(e);
        }
        c.token(cifrado.cifrar(token.autorizacion(), contexto(c)), token.vence());
        conexiones.saveAndFlush(c);
        return token.autorizacion();
    }

    private SiigoConexion exigirConexion() {
        return conexiones.findFirstBy()
                .orElseThrow(() -> ApiProblem.notFound("El consultorio aún no conectó su cuenta de Siigo"));
    }

    private static <T> T llamar(Supplier<T> llamada) {
        try {
            return llamada.get();
        } catch (SiigoException e) {
            throw problema(e);
        }
    }

    /** 0 o 5xx: Siigo no respondió bien (502); 429: el límite de Siigo; lo demás, un error de los datos (400). */
    static ApiProblem problema(SiigoException e) {
        HttpStatus status = e.status() == 0 || e.status() >= 500 || e.status() == 408 ? HttpStatus.BAD_GATEWAY
                : e.status() == 429 ? HttpStatus.TOO_MANY_REQUESTS
                : HttpStatus.BAD_REQUEST;
        return new ApiProblem(status, e.getMessage());
    }

    /** El id del consultorio: va como dato autenticado del cifrado (lo cifrado no sirve en otro consultorio). */
    private static String contexto(SiigoConexion c) {
        return (c.getTenantId() != null ? c.getTenantId() : TenantContext.get()).toString();
    }

    private ConexionSiigo vista(SiigoConexion c) {
        if (c == null) {
            return new ConexionSiigo(false, cifrado.disponible(), null, null, null, null, null, null, null, false);
        }
        return new ConexionSiigo(true, cifrado.disponible(), c.getUsuario(), c.getVerificadaEn(), c.getUltimoError(),
                elegido(c.getComprobanteId(), c.getComprobanteNombre()), elegido(c.getVendedorId(), c.getVendedorNombre()),
                elegido(c.getFormaPagoId(), c.getFormaPagoNombre()),
                elegido(c.getGrupoInventarioId(), c.getGrupoInventarioNombre()), c.lista());
    }

    private static Elegido elegido(Long id, String nombre) {
        return id == null ? null : new Elegido(id, nombre);
    }

    /**
     * Nunca lleva la clave ni el token.
     *
     * @param cifradoDisponible falso: Galenum no tiene la clave de cifrado configurada y no se pueden guardar credenciales
     * @param lista             credenciales verificadas y tipo de factura, vendedor, forma de pago y grupo elegidos
     */
    public record ConexionSiigo(boolean conectada, boolean cifradoDisponible, String usuario, Instant verificadaEn,
                                String ultimoError, Elegido comprobante, Elegido vendedor, Elegido formaPago,
                                Elegido grupoInventario, boolean lista) {
    }

    public record Elegido(long id, String nombre) {
    }

    public record CatalogosSiigo(List<ComprobanteSiigo> comprobantes, List<VendedorSiigo> vendedores,
                                 List<FormaPagoSiigo> formasPago, List<Elegido> gruposInventario) {
    }

    public record ComprobanteSiigo(long id, String codigo, String nombre, String prefijo, boolean electronico) {
    }

    public record VendedorSiigo(long id, String nombre, String correo) {
    }

    public record FormaPagoSiigo(long id, String nombre, String tipo) {
    }
}
