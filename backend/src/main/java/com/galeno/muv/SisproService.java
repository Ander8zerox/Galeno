package com.galeno.muv;

import java.time.Instant;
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
 * inicia sesión en SISPRO y su sesión. La clave se pide en cada inicio de sesión y se descarta; queda el token,
 * cifrado, mientras sirve, para los envíos al MUV. Exige el módulo de RIPS.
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

    /** Quién inicia sesión: su tipo y número de documento. Si cambia, la sesión anterior se descarta. */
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

    /** Inicia sesión en SISPRO con la clave (que no se guarda) y conserva el token cifrado. */
    public ConexionSispro iniciarSesion(String clave) {
        modulos.exigir(Modulo.RIPS);
        if (!cifrado.disponible()) {
            throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE,
                    "Galenum aún no tiene configurado el cifrado de credenciales. Escriba a soporte.");
        }
        SisproConexion c = conexiones.findFirstBy()
                .orElseThrow(() -> ApiProblem.badRequest("Primero guarde el documento de quien tiene el usuario de SISPRO"));
        String nit = nitSinDigito();
        Persona persona = new Persona(c.getTipoDocumento(), c.getNumeroDocumento());
        Token token;
        try {
            token = sispro.iniciarSesion(persona, clave, nit, tipoUsuario(c.getNumeroDocumento(), nit));
        } catch (SisproException e) {
            c.cerrarSesion();
            c.error(e.getMessage());
            conexiones.saveAndFlush(c);
            throw new ApiProblem(e.status() == 400 ? HttpStatus.BAD_REQUEST : HttpStatus.BAD_GATEWAY, e.getMessage());
        }
        String contexto = TenantContext.get().toString();
        UUID usuario = AuthUser.current().id();
        c.sesion(cifrado.cifrar(token.valor(), contexto), token.vence(), usuario);
        c = conexiones.saveAndFlush(c);
        log.info("SISPRO: {} inició sesión para el consultorio {}", usuario, contexto);
        return vista(c);
    }

    /** Descarta el token (la clave nunca se guardó). */
    public ConexionSispro cerrarSesion() {
        modulos.exigir(Modulo.RIPS);
        return conexiones.findFirstBy().map(c -> {
            c.cerrarSesion();
            return vista(conexiones.saveAndFlush(c));
        }).orElseGet(() -> vista(null));
    }

    /**
     * El token vigente del consultorio actual, para enviar al MUV; vacío si no hay sesión (hay que pedir la clave).
     */
    public java.util.Optional<String> token() {
        Instant ahora = Instant.now();
        return conexiones.findFirstBy().filter(c -> c.conSesion(ahora))
                .map(c -> cifrado.descifrar(c.getTokenCifrado(), c.getTenantId().toString()));
    }

    /** PIN si quien inicia sesión es el prestador mismo (su documento es el NIT); RE si es el representante o un delegado. */
    static String tipoUsuario(String numeroDocumento, String nit) {
        return numeroDocumento.equals(nit) ? "PIN" : "RE";
    }

    /** El NIT del consultorio como lo pide SISPRO: sin el dígito de verificación. */
    private String nitSinDigito() {
        String nit = identidad.consultorio(AuthUser.current().tenantId()).nit();
        if (nit == null || nit.isBlank()) {
            throw ApiProblem.badRequest("El consultorio no tiene NIT: escríbalo en RIPS > Prestador");
        }
        return nit.split("-")[0].replaceAll("\\D", "");
    }

    private ConexionSispro vista(SisproConexion c) {
        String nit = identidad.consultorio(AuthUser.current().tenantId()).nit();
        String nitSispro = nit == null ? null : nit.split("-")[0].replaceAll("\\D", "");
        if (c == null) {
            return new ConexionSispro(null, null, nitSispro, null, false, null, null, null, null, sispro.version());
        }
        Instant ahora = Instant.now();
        String quien = c.getVerificadaPor() == null ? null : nombre(c.getVerificadaPor());
        return new ConexionSispro(c.getTipoDocumento(), c.getNumeroDocumento(), nitSispro,
                nitSispro == null ? null : tipoUsuario(c.getNumeroDocumento(), nitSispro), c.conSesion(ahora),
                c.conSesion(ahora) ? c.getTokenVence() : null, c.getVerificadaEn(), quien, c.getUltimoError(), sispro.version());
    }

    private String nombre(UUID usuarioId) {
        try {
            return identidad.profesional(usuarioId).nombre();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * @param tipoUsuario PIN (el prestador mismo) o RE (representante o delegado); lo deduce Galenum
     * @param sesionVence hasta cuándo sirve la sesión; nulo si no hay
     * @param version la del validador que Galenum le informa al Ministerio
     */
    public record ConexionSispro(String tipoDocumento, String numeroDocumento, String nit, String tipoUsuario,
                                 boolean conSesion, Instant sesionVence, Instant verificadaEn, String verificadaPor,
                                 String ultimoError, String version) {
    }
}
