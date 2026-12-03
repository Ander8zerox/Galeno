package com.galeno.muv;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Llamadas a la API FEV-RIPS del Ministerio de Salud (la central, fevrips.sispro.gov.co/fevrips-api, o una instalación
 * propia con el mismo contrato). No guarda nada: recibe la clave o el token de quien llama. Nunca escribe claves ni
 * tokens en los logs.
 *
 * <p>LoginSISPRO exige {@code appVersion}: la versión vigente del validador. Si el Ministerio la sube, responde
 * "…actualice su versión X a la versión de producción del Ministerio de Salud: Y"; el cliente toma Y, reintenta una vez
 * y la recuerda hasta que la API se reinicie (y avisa en el log para fijarla en {@code app.sispro.app-version}).
 */
@Component
class SisproCliente {

    private static final Logger log = LoggerFactory.getLogger(SisproCliente.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern VERSION_VIGENTE =
            Pattern.compile("versi[oó]n de producci[oó]n[^:]*:\\s*([0-9]+(?:\\.[0-9]+)+)", Pattern.CASE_INSENSITIVE);
    /** Si el token no trae vencimiento (exp), se da por bueno 50 minutos. */
    private static final Duration VIGENCIA_SUPUESTA = Duration.ofMinutes(50);

    private final URI base;
    private final Duration timeout;
    private final Duration timeoutEnvio;
    private final HttpClient http;
    private final AtomicReference<String> version;

    SisproCliente(@Value("${app.sispro.url:https://fevrips.sispro.gov.co/fevrips-api}") String url,
                  @Value("${app.sispro.app-version:1.4.11}") String appVersion,
                  @Value("${app.sispro.timeout:60s}") Duration timeout,
                  @Value("${app.sispro.timeout-envio:300s}") Duration timeoutEnvio) {
        this.base = URI.create(url.endsWith("/") ? url : url + "/");
        this.version = new AtomicReference<>(appVersion);
        this.timeout = timeout;
        this.timeoutEnvio = timeoutEnvio;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    /** La persona que inicia sesión: la que tiene el usuario de SISPRO del consultorio. */
    record Persona(String tipoDocumento, String numeroDocumento) {
    }

    record Token(String valor, Instant vence) {
    }

    /**
     * POST api/Auth/LoginSISPRO. {@code tipoUsuario}: PIN si la persona es el prestador (su documento es el NIT);
     * RE si es el representante o un usuario de la entidad.
     */
    Token iniciarSesion(Persona persona, String clave, String nit, String tipoUsuario) {
        String v = version.get();
        JsonNode r = login(persona, clave, nit, tipoUsuario, v);
        if (!r.path("login").asBoolean(false)) {
            String vigente = versionVigente(errores(r));
            if (vigente != null && !vigente.equals(v)) {
                log.warn("SISPRO pide la versión {} del validador (Galenum usaba {}): fíjela en app.sispro.app-version", vigente, v);
                version.compareAndSet(v, vigente);
                r = login(persona, clave, nit, tipoUsuario, vigente);
            }
        }
        String token = texto(r, "token");
        if (!r.path("login").asBoolean(false) || token == null) {
            List<String> errores = errores(r);
            log.info("SISPRO no aceptó el inicio de sesión ({} errores)", errores.size());
            throw new SisproException(400, errores.isEmpty()
                    ? "El Ministerio no aceptó el inicio de sesión en SISPRO."
                    : "El Ministerio no aceptó el inicio de sesión en SISPRO: " + String.join(" ", errores));
        }
        return new Token(token, vencimiento(token, Instant.now()));
    }

    /** Lo que respondió el MUV a un envío: el código HTTP y el cuerpo tal cual. */
    record Respuesta(int status, byte[] cuerpo) {
    }

    /**
     * POST de un paquete al MUV (p. ej. api/PaquetesFevRips/CargarFevRips) con el token de LoginSISPRO. Devuelve la
     * respuesta sea cual sea el código: el resultado de la validación viene en el cuerpo (también con 4xx). Solo lanza
     * {@link SisproException} si no hubo respuesta.
     */
    Respuesta cargar(String token, String ruta, String cuerpoJson) {
        HttpRequest req = HttpRequest.newBuilder(base.resolve(ruta))
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .header("Authorization", "Bearer " + token).timeout(timeoutEnvio)
                .POST(HttpRequest.BodyPublishers.ofString(cuerpoJson, StandardCharsets.UTF_8)).build();
        try {
            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            log.info("MUV respondió {} a {}", resp.statusCode(), ruta);
            return new Respuesta(resp.statusCode(), resp.body());
        } catch (IOException e) {
            log.warn("El MUV no respondió ({}): {}", ruta, e.toString());
            throw new SisproException(0, "El Ministerio (MUV) no respondió.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SisproException(0, "Se interrumpió el envío al Ministerio (MUV)");
        }
    }

    String version() {
        return version.get();
    }

    private JsonNode login(Persona persona, String clave, String nit, String tipoUsuario, String appVersion) {
        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("persona", Map.of("identificacion", Map.of("tipo", persona.tipoDocumento(), "numero", persona.numeroDocumento())));
        cuerpo.put("clave", clave);
        cuerpo.put("nit", nit);
        cuerpo.put("tipoUsuario", tipoUsuario);
        cuerpo.put("appVersion", appVersion);
        cuerpo.put("tipoMecanismoValidacion", 1);
        HttpRequest req = HttpRequest.newBuilder(base.resolve("api/Auth/LoginSISPRO"))
                .header("Content-Type", "application/json").header("Accept", "application/json").timeout(timeout)
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(cuerpo))).build();
        HttpResponse<String> resp;
        try {
            resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            log.warn("SISPRO no respondió ({}): {}", req.uri().getHost(), e.toString());
            throw new SisproException(0, "No se pudo conectar con el Ministerio (SISPRO). Intente de nuevo en unos minutos.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SisproException(0, "Se interrumpió la conexión con el Ministerio (SISPRO)");
        }
        JsonNode cuerpoRespuesta = leer(resp.body());
        // Con datos inválidos responde 200 con login=false y los errores; un 4xx/5xx sin cuerpo es otra cosa
        if (resp.statusCode() / 100 != 2 && cuerpoRespuesta.path("login").isMissingNode()) {
            log.info("SISPRO respondió {} al inicio de sesión", resp.statusCode());
            throw new SisproException(resp.statusCode(), resp.statusCode() >= 500
                    ? "El Ministerio (SISPRO) no está respondiendo bien (error " + resp.statusCode() + "). Intente más tarde."
                    : "El Ministerio (SISPRO) rechazó la petición (error " + resp.statusCode() + ").");
        }
        return cuerpoRespuesta;
    }

    /** La versión que pide el Ministerio, si el error es por una versión desactualizada. */
    static String versionVigente(List<String> errores) {
        for (String e : errores) {
            Matcher m = VERSION_VIGENTE.matcher(e);
            if (m.find()) {
                return m.group(1);
            }
        }
        return null;
    }

    /** El vencimiento (exp) del JWT; si no se puede leer, {@link #VIGENCIA_SUPUESTA}. Un minuto de margen. */
    static Instant vencimiento(String token, Instant ahora) {
        String[] partes = token.split("\\.");
        if (partes.length >= 2) {
            try {
                JsonNode carga = JSON.readTree(Base64.getUrlDecoder().decode(partes[1]));
                long exp = carga.path("exp").asLong(0);
                if (exp > 0) {
                    return Instant.ofEpochSecond(exp).minusSeconds(60);
                }
            } catch (IllegalArgumentException | JacksonException e) {
                // no es un JWT legible: se supone la vigencia
            }
        }
        return ahora.plus(VIGENCIA_SUPUESTA);
    }

    static List<String> errores(JsonNode r) {
        List<String> lista = new ArrayList<>();
        for (JsonNode e : r.path("errors")) {
            String t = e.isString() ? e.asString() : texto(e, "message");
            if (t != null && !t.isBlank()) {
                lista.add(t.trim());
            }
        }
        return lista;
    }

    private static JsonNode leer(String cuerpo) {
        if (cuerpo == null || cuerpo.isBlank()) {
            return JSON.createObjectNode();
        }
        try {
            return JSON.readTree(cuerpo);
        } catch (JacksonException e) {
            return JSON.createObjectNode();
        }
    }

    private static String texto(JsonNode n, String campo) {
        JsonNode v = n.path(campo);
        return v.isMissingNode() || v.isNull() ? null : v.asString();
    }

    static class SisproException extends RuntimeException {

        private final int status;

        SisproException(int status, String mensaje) {
            super(mensaje);
            this.status = status;
        }

        int status() {
            return status;
        }
    }
}
