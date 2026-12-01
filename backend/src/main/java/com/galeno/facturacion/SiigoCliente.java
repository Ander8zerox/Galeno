package com.galeno.facturacion;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Llamadas a la API de Siigo (developers.siigo.com/docs/siigoapi). No guarda nada: recibe las credenciales o el token
 * de quien llama. Todas las peticiones llevan {@code Partner-Id}, el mismo para todos los consultorios (Siigo bloquea a
 * quien envía valores falsos). Nunca escribe credenciales ni tokens en los logs.
 */
@Component
class SiigoCliente {

    private static final Logger log = LoggerFactory.getLogger(SiigoCliente.class);
    private static final Pattern PARTNER_ID = Pattern.compile("[A-Za-z0-9]{3,100}");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Siigo responde de a 100 como mucho; 20 páginas son 2.000 usuarios. */
    private static final int PAGINA = 100;
    private static final int MAX_PAGINAS = 20;

    private final URI base;
    private final String partnerId;
    private final Duration timeout;
    private final HttpClient http;

    SiigoCliente(@Value("${app.siigo.url:https://api.siigo.com}") String url,
                 @Value("${app.siigo.partner-id:Galenum}") String partnerId,
                 @Value("${app.siigo.timeout:120s}") Duration timeout) {
        if (!PARTNER_ID.matcher(partnerId).matches()) {
            throw new IllegalStateException("app.siigo.partner-id: de 3 a 100 letras o números, sin espacios");
        }
        this.base = URI.create(url.endsWith("/") ? url : url + "/");
        this.partnerId = partnerId;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    /** El token y cuándo vence. {@code autorizacion} es el valor completo del encabezado (p. ej. "Bearer eyJ…"). */
    record Token(String autorizacion, Instant vence) {
    }

    /** Tipo de factura de venta (FV) configurado en Siigo Nube. */
    record Comprobante(long id, String codigo, String nombre, String prefijo, boolean activo, boolean electronico) {
    }

    record Vendedor(long id, String nombre, String correo, boolean activo) {
    }

    record FormaPago(long id, String nombre, String tipo, boolean activo) {
    }

    /** POST /auth con el usuario y la clave de la API. El token dura 24 h ({@code expires_in}). */
    Token autenticar(String usuario, String clave) {
        String cuerpo = JSON.writeValueAsString(Map.of("username", usuario, "access_key", clave));
        JsonNode r = enviar(HttpRequest.newBuilder(base.resolve("auth"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(cuerpo)), true);
        String token = texto(r, "access_token");
        if (token == null) {
            throw new SiigoException(200, null, "Siigo no devolvió el token de acceso");
        }
        String tipo = texto(r, "token_type");
        long segundos = r.path("expires_in").asLong(86_400);
        // Un minuto de margen: mejor renovar antes que usar uno vencido
        return new Token((tipo == null ? "Bearer" : tipo) + " " + token, Instant.now().plusSeconds(Math.max(60, segundos - 60)));
    }

    /** GET /v1/document-types?type=FV: los tipos de factura de venta. */
    List<Comprobante> comprobantes(String autorizacion) {
        List<Comprobante> lista = new ArrayList<>();
        for (JsonNode c : get(autorizacion, "v1/document-types?type=FV")) {
            String tipoElectronico = texto(c, "electronic_type");
            lista.add(new Comprobante(c.path("id").asLong(), texto(c, "code"), texto(c, "name"), texto(c, "prefix"),
                    c.path("active").asBoolean(true),
                    tipoElectronico != null && !"NoElectronic".equalsIgnoreCase(tipoElectronico)));
        }
        return lista;
    }

    /** GET /v1/users, todas las páginas: los usuarios de Siigo Nube, que hacen de vendedor en la factura. */
    List<Vendedor> vendedores(String autorizacion) {
        List<Vendedor> lista = new ArrayList<>();
        for (int pagina = 1; pagina <= MAX_PAGINAS; pagina++) {
            JsonNode r = get(autorizacion, "v1/users?page=" + pagina + "&page_size=" + PAGINA);
            JsonNode resultados = r.path("results");
            for (JsonNode u : resultados) {
                String nombre = String.join(" ", List.of(valor(texto(u, "first_name")), valor(texto(u, "last_name")))).trim();
                lista.add(new Vendedor(u.path("id").asLong(), nombre.isEmpty() ? valor(texto(u, "username")) : nombre,
                        texto(u, "email"), u.path("active").asBoolean(true)));
            }
            long total = r.path("pagination").path("total_results").asLong(lista.size());
            if (resultados.size() < PAGINA || lista.size() >= total) {
                break;
            }
        }
        return lista;
    }

    /** GET /v1/payment-types?document_type=FV: las formas de pago que acepta la factura de venta. */
    List<FormaPago> formasPago(String autorizacion) {
        List<FormaPago> lista = new ArrayList<>();
        for (JsonNode f : get(autorizacion, "v1/payment-types?document_type=" + URLEncoder.encode("FV", StandardCharsets.UTF_8))) {
            lista.add(new FormaPago(f.path("id").asLong(), texto(f, "name"), texto(f, "type"), f.path("active").asBoolean(true)));
        }
        return lista;
    }

    private JsonNode get(String autorizacion, String ruta) {
        return enviar(HttpRequest.newBuilder(base.resolve(ruta)).header("Authorization", autorizacion).GET(), false);
    }

    private JsonNode enviar(HttpRequest.Builder peticion, boolean autenticacion) {
        HttpRequest req = peticion.header("Partner-Id", partnerId).header("Accept", "application/json").timeout(timeout).build();
        HttpResponse<String> resp;
        try {
            resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            log.warn("Siigo no respondió ({} {}): {}", req.method(), req.uri().getPath(), e.toString());
            throw new SiigoException(0, null, "Siigo no respondió. Intente de nuevo en unos minutos.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SiigoException(0, null, "Se interrumpió la llamada a Siigo");
        }
        JsonNode cuerpo = leer(resp.body());
        if (resp.statusCode() / 100 == 2) {
            return cuerpo;
        }
        JsonNode error = cuerpo.path("Errors").path(0);
        String codigo = texto(error, "Code");
        String mensaje = texto(error, "Message");
        log.info("Siigo respondió {} a {} {} (código {})", resp.statusCode(), req.method(), req.uri().getPath(), codigo);
        throw new SiigoException(resp.statusCode(), codigo, mensaje(resp.statusCode(), codigo, mensaje, autenticacion));
    }

    /** El mensaje para quien configura la conexión: en español, sin datos de la petición. */
    static String mensaje(int status, String codigo, String mensajeSiigo, boolean autenticacion) {
        if (status == 401 || (autenticacion && status == 400)) {
            return autenticacion
                    ? "Siigo no aceptó el usuario o la clave de la API. Revíselos en Siigo Nube > Alianzas > Mi credencial API."
                    : "Siigo rechazó el acceso: el usuario de la API pudo ser bloqueado o su clave restablecida.";
        }
        if (status == 403) {
            return "El usuario de la API no tiene permiso en Siigo. La API solo está en los planes Premium, Emprendedor e Independiente.";
        }
        if (status == 429) {
            return "Siigo limita las consultas por minuto. Intente de nuevo en un momento.";
        }
        if (status >= 500 || status == 408) {
            return "Siigo no está respondiendo bien (error " + status + "). Intente de nuevo en unos minutos.";
        }
        String detalle = mensajeSiigo == null ? "sin detalle" : mensajeSiigo;
        return "Siigo respondió: " + detalle + (codigo == null ? "" : " (" + codigo + ")");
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
        JsonNode v = n.get(campo);
        return v == null || v.isNull() ? null : v.asString();
    }

    private static String valor(String s) {
        return s == null ? "" : s;
    }

    /** Error de Siigo o de la red. {@code status} 0: no hubo respuesta. */
    static class SiigoException extends RuntimeException {

        private final int status;
        private final String codigo;

        SiigoException(int status, String codigo, String mensaje) {
            super(mensaje);
            this.status = status;
            this.codigo = codigo;
        }

        int status() {
            return status;
        }

        String codigo() {
            return codigo;
        }

        /** El token ya no sirve (vencido, usuario bloqueado o clave restablecida). */
        boolean accesoRechazado() {
            return status == 401;
        }
    }
}
