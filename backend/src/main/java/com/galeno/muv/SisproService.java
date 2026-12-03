package com.galeno.muv;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.galeno.identidad.IdentidadService;
import com.galeno.modulos.Modulo;
import com.galeno.modulos.ModulosService;
import com.galeno.muv.SisproCliente.Persona;
import com.galeno.muv.SisproCliente.SisproException;
import com.galeno.muv.SisproCliente.Token;
import com.galeno.shared.security.AuthUser;
import com.galeno.shared.security.CifradoSecretos;
import com.galeno.shared.tenancy.TenantContext;
import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

/**
 * La conexión del consultorio con la API FEV-RIPS del Ministerio (docs/diseno-rips.md, Fase 3, entrega 2): quién
 * inicia sesión en SISPRO y su sesión. Por defecto la clave se pide en cada inicio de sesión y se descarta; queda el
 * token, cifrado, mientras sirve. Si el consultorio autoriza "Recordar la clave", se guarda cifrada y Galenum renueva la
 * sesión solo cuando el Ministerio la cierra. Exige el módulo de RIPS.
 *
 * <p>Sin {@code @Transactional}: el Ministerio puede tardar y no se retiene una conexión a la base mientras tanto.
 */
@Service
public class SisproService {

    private static final Logger log = LoggerFactory.getLogger(SisproService.class);
    /** Los documentos con los que una persona tiene usuario en SISPRO. */
    static final Set<String> TIPOS_DOCUMENTO = Set.of("CC", "CE", "PA", "PT");
    private static final Pattern NUMERO = Pattern.compile("[0-9A-Za-z]{3,20}");

    private final SisproConexionRepository conexiones;
    private final SisproCliente sispro;
    private final CifradoSecretos cifrado;
    private final ModulosService modulos;
    private final IdentidadService identidad;

    SisproService(SisproConexionRepository conexiones, SisproCliente sispro, CifradoSecretos cifrado, ModulosService modulos,
                  IdentidadService identidad) {
        this.conexiones = conexiones;
        this.sispro = sispro;
        this.cifrado = cifrado;
        this.modulos = modulos;
        this.identidad = identidad;
    }

    public ConexionSispro ver() {
        modulos.exigir(Modulo.RIPS);
        return vista(conexiones.findFirstBy().orElse(null));
    }

    /** Quién inicia sesión: su tipo y número de documento. Si cambia, la sesión y la clave recordada se descartan. */
    public ConexionSispro persona(String tipoDocumento, String numeroDocumento) {
        modulos.exigir(Modulo.RIPS);
        String tipo = tipoDocumento.trim().toUpperCase();
        String numero = numeroDocumento.replaceAll("[\\s.]", "");
        if (!TIPOS_DOCUMENTO.contains(tipo)) {
            throw ApiProblem.badRequest("Tipo de documento no válido: use CC, CE, PA o PT");
        }
        if (!NUMERO.matcher(numero).matches()) {
            throw ApiProblem.badRequest("El número de documento tiene de 3 a 20 números o letras");
        }
        SisproConexion c = conexiones.findFirstBy().map(x -> {
            x.persona(tipo, numero);
            return x;
        }).orElseGet(() -> new SisproConexion(tipo, numero));
        return vista(conexiones.saveAndFlush(c));
    }

    /**
     * Inicia sesión en SISPRO y conserva el token cifrado. Sin clave, usa la recordada. {@code recordar}: guardar la
     * clave escrita (cifrada) para renovar la sesión; en falso, se olvida la que hubiera.
     */
    public ConexionSispro iniciarSesion(String clave, boolean recordar) {
        modulos.exigir(Modulo.RIPS);
        exigirCifrado();
        SisproConexion c = conexiones.findFirstBy()
                .orElseThrow(() -> ApiProblem.badRequest("Primero guarde el documento de quien tiene el usuario de SISPRO"));
        String contexto = TenantContext.get().toString();
        boolean escrita = clave != null && !clave.isBlank();
        if (!escrita && !c.claveRecordada()) {
            throw ApiProblem.badRequest("Escriba la clave de SISPRO");
        }
        String usar = escrita ? clave : cifrado.descifrar(c.getClaveCifrada(), contexto);
        UUID usuario = AuthUser.current().id();
        try {
            abrirSesion(c, usar, usuario, contexto);
        } catch (SisproException e) {
            if (!escrita && e.status() == 400) {
                c.olvidarClave();
            }
            c.error(e.getMessage());
            conexiones.saveAndFlush(c);
            throw new ApiProblem(e.status() == 400 ? HttpStatus.BAD_REQUEST : HttpStatus.BAD_GATEWAY, e.getMessage());
        }
        if (escrita && recordar) {
            c.recordarClave(cifrado.cifrar(clave, contexto), usuario);
        } else if (escrita) {
            c.olvidarClave();
        }
        c = conexiones.saveAndFlush(c);
        log.info("SISPRO: {} inició sesión para el consultorio {} (clave recordada: {})", usuario, contexto, c.claveRecordada());
        return vista(c);
    }

    /** Descarta el token y la clave recordada. */
    public ConexionSispro cerrarSesion() {
        modulos.exigir(Modulo.RIPS);
        return conexiones.findFirstBy().map(c -> {
            c.cerrarSesion();
            c.olvidarClave();
            return vista(conexiones.saveAndFlush(c));
        }).orElseGet(() -> vista(null));
    }

    /** Olvida la clave recordada; la sesión abierta sigue hasta que el Ministerio la cierre. */
    public ConexionSispro olvidarClave() {
        modulos.exigir(Modulo.RIPS);
        return conexiones.findFirstBy().map(c -> {
            c.olvidarClave();
            return vista(conexiones.saveAndFlush(c));
        }).orElseGet(() -> vista(null));
    }

    /**
     * El token vigente del consultorio actual, para enviar al MUV. Si venció y la clave está recordada, inicia sesión de
     * nuevo (sirve en segundo plano: no usa la sesión de Galenum). Vacío si no hay cómo: hay que pedir la clave.
     */
    public Optional<String> token() {
        SisproConexion c = conexiones.findFirstBy().orElse(null);
        if (c == null) {
            return Optional.empty();
        }
        String contexto = c.getTenantId().toString();
        if (!c.conSesion(Instant.now())) {
            if (!c.claveRecordada() || !cifrado.disponible()) {
                return Optional.empty();
            }
            try {
                abrirSesion(c, cifrado.descifrar(c.getClaveCifrada(), contexto), c.getClaveAutorizadaPor(), contexto);
            } catch (SisproException e) {
                if (e.status() == 400) {
                    c.olvidarClave(); // la cambiaron en SISPRO: hay que escribirla de nuevo
                }
                c.error(e.getMessage());
                conexiones.saveAndFlush(c);
                log.info("SISPRO: no se pudo renovar la sesión del consultorio {} ({})", contexto, e.status());
                return Optional.empty();
            }
            c = conexiones.saveAndFlush(c);
            log.info("SISPRO: sesión renovada con la clave recordada del consultorio {}", contexto);
        }
        return Optional.of(cifrado.descifrar(c.getTokenCifrado(), contexto));
    }

    /** Las rutas de la API FEV-RIPS para cada tipo de paquete. */
    public enum Paquete {
        FACTURA("api/PaquetesFevRips/CargarFevRips"),
        SIN_FACTURA("api/PaquetesFevRips/CargarRipsSinFactura");

        private final String ruta;

        Paquete(String ruta) {
            this.ruta = ruta;
        }
    }

    /** El código HTTP y el cuerpo de la respuesta del MUV (con el resultado de la validación). */
    public record RespuestaMuv(int status, byte[] cuerpo) {
    }

    /**
     * Entrega un paquete al MUV con la sesión del consultorio actual (sirve en segundo plano). Si el Ministerio dice que
     * la sesión ya no sirve (401/403), la cierra y, con la clave recordada, abre otra y reintenta una vez.
     *
     * @throws EnvioMuvException sin sesión posible, o si el Ministerio no respondió o falló de su lado (5xx, 408, 429)
     */
    public RespuestaMuv enviar(Paquete paquete, String cuerpoJson) {
        for (int vuelta = 0; vuelta < 2; vuelta++) {
            String token = token().orElseThrow(() -> new EnvioMuvException(EnvioMuvException.Causa.SIN_SESION,
                    "No hay sesión en SISPRO: inicie sesión en RIPS > Ministerio (SISPRO) y vuelva a enviar."));
            SisproCliente.Respuesta r;
            try {
                r = sispro.cargar(token, paquete.ruta, cuerpoJson);
            } catch (SisproException e) {
                throw new EnvioMuvException(EnvioMuvException.Causa.PASAJERO, e.getMessage());
            }
            if (r.status() == 401 || r.status() == 403) {
                conexiones.findFirstBy().ifPresent(c -> {
                    c.cerrarSesion();
                    conexiones.saveAndFlush(c);
                });
                continue;
            }
            if (r.status() >= 500 || r.status() == 408 || r.status() == 429) {
                throw new EnvioMuvException(EnvioMuvException.Causa.PASAJERO,
                        "El Ministerio (MUV) no está respondiendo bien (error " + r.status() + ").");
            }
            return new RespuestaMuv(r.status(), r.cuerpo());
        }
        throw new EnvioMuvException(EnvioMuvException.Causa.SIN_SESION,
                "La sesión de SISPRO venció: inicie sesión en RIPS > Ministerio (SISPRO) y vuelva a enviar.");
    }

    /** Si hay cómo enviar ya: sesión abierta o clave recordada. */
    public boolean puedeEnviar() {
        return conexiones.findFirstBy().map(c -> c.conSesion(Instant.now()) || c.claveRecordada()).orElse(false);
    }

    /** PIN si quien inicia sesión es el prestador mismo (su documento es el NIT); RE si es el representante o un delegado. */
    static String tipoUsuario(String numeroDocumento, String nit) {
        return numeroDocumento.equals(nit) ? "PIN" : "RE";
    }

    private void abrirSesion(SisproConexion c, String clave, UUID usuario, String contexto) {
        String nit = nitSinDigito(c.getTenantId() != null ? c.getTenantId() : TenantContext.get());
        Token token = sispro.iniciarSesion(new Persona(c.getTipoDocumento(), c.getNumeroDocumento()), clave, nit,
                tipoUsuario(c.getNumeroDocumento(), nit));
        c.sesion(cifrado.cifrar(token.valor(), contexto), token.vence(), usuario);
    }

    private void exigirCifrado() {
        if (!cifrado.disponible()) {
            throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE,
                    "Galenum aún no tiene configurado el cifrado de credenciales. Escriba a soporte.");
        }
    }

    /** El NIT del consultorio como lo pide SISPRO: sin el dígito de verificación. */
    private String nitSinDigito(UUID consultorioId) {
        String nit = nit(consultorioId);
        if (nit == null) {
            throw ApiProblem.badRequest("El consultorio no tiene NIT: escríbalo en RIPS > Prestador");
        }
        return nit;
    }

    private String nit(UUID consultorioId) {
        String nit = identidad.consultorio(consultorioId).nit();
        return nit == null || nit.isBlank() ? null : nit.split("-")[0].replaceAll("\\D", "");
    }

    private ConexionSispro vista(SisproConexion c) {
        String nitSispro = nit(TenantContext.get());
        if (c == null) {
            return new ConexionSispro(null, null, nitSispro, null, false, null, null, null, null, false, null, null,
                    sispro.version());
        }
        Instant ahora = Instant.now();
        return new ConexionSispro(c.getTipoDocumento(), c.getNumeroDocumento(), nitSispro,
                nitSispro == null ? null : tipoUsuario(c.getNumeroDocumento(), nitSispro), c.conSesion(ahora),
                c.conSesion(ahora) ? c.getTokenVence() : null, c.getVerificadaEn(), nombre(c.getVerificadaPor()),
                c.getUltimoError(), c.claveRecordada(), c.getClaveAutorizadaEn(), nombre(c.getClaveAutorizadaPor()),
                sispro.version());
    }

    private String nombre(UUID usuarioId) {
        if (usuarioId == null) {
            return null;
        }
        try {
            return identidad.profesional(usuarioId).nombre();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * @param tipoUsuario PIN (el prestador mismo) o RE (representante o delegado); lo deduce Galenum
     * @param sesionVence hasta cuándo sirve la sesión; nulo si no hay
     * @param claveRecordada si Galenum guarda la clave (cifrada) para renovar la sesión; con quién y cuándo lo autorizó
     * @param version la del validador que Galenum le informa al Ministerio
     */
    public record ConexionSispro(String tipoDocumento, String numeroDocumento, String nit, String tipoUsuario,
                                 boolean conSesion, Instant sesionVence, Instant verificadaEn, String verificadaPor,
                                 String ultimoError, boolean claveRecordada, Instant claveAutorizadaEn,
                                 String claveAutorizadaPor, String version) {
    }
}
