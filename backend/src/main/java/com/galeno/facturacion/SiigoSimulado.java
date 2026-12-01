package com.galeno.facturacion;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Hidden;

/**
 * Siigo de mentira para desarrollo y pruebas E2E (solo con el perfil local; {@code app.siigo.url} apunta aquí). Responde
 * con la forma de la documentación oficial. Cualquier usuario entra salvo si la clave empieza por "mala" (401).
 */
@Hidden
@Profile("local")
@RestController
@RequestMapping("/api/v1/dev/siigo")
class SiigoSimulado {

    private final Map<String, Boolean> tokens = new ConcurrentHashMap<>();
    private final com.galeno.shared.pdf.PdfRenderer pdfs;

    SiigoSimulado(com.galeno.shared.pdf.PdfRenderer pdfs) {
        this.pdfs = pdfs;
    }

    private static String escapar(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    @PostMapping("/auth")
    ResponseEntity<?> auth(@RequestHeader(name = "Partner-Id", required = false) String partnerId,
                           @RequestBody Map<String, String> cuerpo) {
        if (partnerId == null) {
            return error(400, "header_required", "The header Partner-Id is required");
        }
        String clave = cuerpo.getOrDefault("access_key", "");
        if (clave.isBlank() || clave.startsWith("mala")) {
            return error(401, "unauthorized", "Invalid username or access_key");
        }
        String token = "simulado-" + UUID.randomUUID();
        tokens.put(token, true);
        return ResponseEntity.status(201).body(Map.of("access_token", token, "expires_in", 86400, "token_type", "Bearer",
                "scope", "Siigo API"));
    }

    @GetMapping("/v1/document-types")
    ResponseEntity<?> comprobantes(@RequestHeader(name = "Authorization", required = false) String auth,
                                   @RequestParam String type) {
        if (!valido(auth)) {
            return error(401, "unauthorized", "Invalid token");
        }
        return ResponseEntity.ok(List.of(
                Map.of("id", 24446, "code", "1", "name", "Factura de venta", "type", type, "active", true,
                        "electronic_type", "NoElectronic", "prefix", "FV-1"),
                Map.of("id", 24447, "code", "2", "name", "Factura electrónica sector salud", "type", type, "active", true,
                        "electronic_type", "ElectronicInvoice", "prefix", "FES"),
                Map.of("id", 24448, "code", "3", "name", "Factura inactiva", "type", type, "active", false,
                        "electronic_type", "ElectronicInvoice", "prefix", "FX")));
    }

    @GetMapping("/v1/users")
    ResponseEntity<?> usuarios(@RequestHeader(name = "Authorization", required = false) String auth,
                               @RequestParam(defaultValue = "1") int page) {
        if (!valido(auth)) {
            return error(401, "unauthorized", "Invalid token");
        }
        List<Map<String, Object>> usuarios = page > 1 ? List.of() : List.of(
                Map.of("id", 629, "username", "admin", "first_name", "Laura", "last_name", "Gómez", "email",
                        "laura@consultorio.test", "active", true, "identification", "1000000001"),
                Map.of("id", 630, "username", "inactivo", "first_name", "Pedro", "last_name", "Ruiz", "email",
                        "pedro@consultorio.test", "active", false, "identification", "1000000002"));
        return ResponseEntity.ok(Map.of("pagination", Map.of("page", page, "page_size", 100, "total_results", 2),
                "results", usuarios));
    }

    @GetMapping("/v1/payment-types")
    ResponseEntity<?> formasPago(@RequestHeader(name = "Authorization", required = false) String auth,
                                 @RequestParam(name = "document_type", required = false) String tipo) {
        if (!valido(auth)) {
            return error(401, "unauthorized", "Invalid token");
        }
        if (tipo == null) {
            return error(400, "parameter_required", "The field document_type is required");
        }
        return ResponseEntity.ok(List.of(
                Map.of("id", 5636, "name", "Efectivo", "type", "Cartera", "active", true, "due_date", false),
                Map.of("id", 5637, "name", "Crédito", "type", "Cartera", "active", true, "due_date", true)));
    }

    @GetMapping("/v1/account-groups")
    ResponseEntity<?> grupos(@RequestHeader(name = "Authorization", required = false) String auth) {
        if (!valido(auth)) {
            return error(401, "unauthorized", "Invalid token");
        }
        return ResponseEntity.ok(List.of(Map.of("id", 1253, "name", "Servicios de salud", "active", true),
                Map.of("id", 1254, "name", "Productos", "active", true)));
    }

    // --- productos y facturas ---

    private final Map<String, Map<String, Object>> productos = new ConcurrentHashMap<>();
    /** id de Siigo → factura; llave de idempotencia → id. */
    private final Map<String, Map<String, Object>> facturas = new ConcurrentHashMap<>();
    private final Map<String, String> porLlave = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger consecutivo = new java.util.concurrent.atomic.AtomicInteger(100);
    /** Segundos hasta que la "DIAN" responde. */
    static final long SEGUNDOS_DIAN = 20;

    @GetMapping("/v1/products")
    ResponseEntity<?> productos(@RequestHeader(name = "Authorization", required = false) String auth,
                                @RequestParam(required = false) String code) {
        if (!valido(auth)) {
            return error(401, "unauthorized", "Invalid token");
        }
        List<Map<String, Object>> r = productos.values().stream().filter(p -> code == null || code.equals(p.get("code"))).toList();
        return ResponseEntity.ok(Map.of("pagination", Map.of("page", 1, "page_size", 25, "total_results", r.size()), "results", r));
    }

    @PostMapping("/v1/products")
    ResponseEntity<?> crearProducto(@RequestHeader(name = "Authorization", required = false) String auth,
                                    @RequestBody Map<String, Object> p) {
        if (!valido(auth)) {
            return error(401, "unauthorized", "Invalid token");
        }
        if (p.get("account_group") == null) {
            return error(400, "parameter_required", "The field account_group is required");
        }
        if (productos.containsKey((String) p.get("code"))) {
            return error(400, "already_exists", "The code already exists");
        }
        Map<String, Object> nuevo = new java.util.HashMap<>(p);
        nuevo.put("id", UUID.randomUUID().toString());
        productos.put((String) p.get("code"), nuevo);
        return ResponseEntity.status(201).body(nuevo);
    }

    /**
     * Crea la factura "en proceso" (Draft); la "DIAN" la acepta a los {@link #SEGUNDOS_DIAN} s. Para probar errores:
     * una dirección con "rechazo" la rechaza; con "invalida", Siigo responde 400.
     */
    @SuppressWarnings("unchecked")
    @PostMapping("/v1/invoices")
    ResponseEntity<?> crearFactura(@RequestHeader(name = "Authorization", required = false) String auth,
                                   @RequestHeader(name = "Idempotency-Key", required = false) String llave,
                                   @RequestBody Map<String, Object> f) {
        if (!valido(auth)) {
            return error(401, "unauthorized", "Invalid token");
        }
        if (llave != null && porLlave.containsKey(llave)) {
            return ResponseEntity.status(201).body(respuesta(facturas.get(porLlave.get(llave))));
        }
        for (Map<String, Object> i : (List<Map<String, Object>>) f.get("items")) {
            if (!productos.containsKey((String) i.get("code"))) {
                return error(400, "invalid_code", "The product code " + i.get("code") + " doesn't exist");
            }
        }
        Map<String, Object> cliente = (Map<String, Object>) f.get("customer");
        // Un cliente empresa (la EPS) va solo con su NIT: ya existe en Siigo
        Map<String, Object> dir = (Map<String, Object>) cliente.get("address");
        String direccion = dir == null ? "" : String.valueOf(dir.get("address"));
        if (direccion.contains("invalida")) {
            return error(400, "invalid_address", "The customer address is invalid");
        }
        String id = UUID.randomUUID().toString();
        Map<String, Object> nueva = new java.util.HashMap<>();
        nueva.put("id", id);
        nueva.put("name", "FES-" + consecutivo.incrementAndGet());
        nueva.put("creada", java.time.Instant.now());
        nueva.put("rechazar", direccion.contains("rechazo"));
        Map<String, Object> salud = (Map<String, Object>) f.getOrDefault("healthcare_company", Map.of());
        nueva.put("desde", salud.getOrDefault("period_start", f.get("date")));
        nueva.put("hasta", salud.getOrDefault("period_end", f.get("date")));
        facturas.put(id, nueva);
        if (llave != null) {
            porLlave.put(llave, id);
        }
        return ResponseEntity.status(201).body(respuesta(nueva));
    }

    @GetMapping("/v1/invoices/{id}")
    ResponseEntity<?> factura(@RequestHeader(name = "Authorization", required = false) String auth,
                              @org.springframework.web.bind.annotation.PathVariable String id) {
        if (!valido(auth)) {
            return error(401, "unauthorized", "Invalid token");
        }
        Map<String, Object> f = facturas.get(id);
        return f == null ? error(404, "not_found", "Invoice not found") : ResponseEntity.ok(respuesta(f));
    }

    @GetMapping("/v1/invoices/{id}/pdf")
    ResponseEntity<?> pdf(@RequestHeader(name = "Authorization", required = false) String auth,
                          @org.springframework.web.bind.annotation.PathVariable String id) {
        if (!valido(auth)) {
            return error(401, "unauthorized", "Invalid token");
        }
        // Sin exigir que la factura exista: el simulado guarda en memoria y la olvida al reiniciar la API
        Map<String, Object> f = facturas.get(id);
        String nombre = f == null ? "(la API se reinició: el simulado ya no la recuerda)" : String.valueOf(f.get("name"));
        String xhtml = """
                <html><head><style>body { font-family: sans-serif; margin: 2cm; } h1 { font-size: 18pt; }
                p { font-size: 11pt; } .aviso { color: #b00; }</style></head><body>
                <h1>Factura electrónica de prueba</h1>
                <p class="aviso">Documento generado por el Siigo simulado de Galenum (solo en desarrollo). No es una factura real.</p>
                <p>Factura: %s</p><p>Id en Siigo: %s</p>
                </body></html>
                """.formatted(escapar(nombre), escapar(id));
        return ResponseEntity.ok(Map.of("id", id, "base64", java.util.Base64.getEncoder().encodeToString(pdfs.render(xhtml))));
    }

    /**
     * Un XML mínimo de factura (UBL) con lo que el lote de RIPS lee: número (sin guion, como el de la DIAN), período y
     * NIT del emisor. El simulado no sabe el NIT del consultorio: va 900000000 (el RIPS avisará que no coincide).
     */
    @GetMapping("/v1/invoices/{id}/xml")
    ResponseEntity<?> xml(@RequestHeader(name = "Authorization", required = false) String auth,
                          @org.springframework.web.bind.annotation.PathVariable String id) {
        if (!valido(auth)) {
            return error(401, "unauthorized", "Invalid token");
        }
        Map<String, Object> f = facturas.get(id);
        if (f == null) {
            return error(404, "not_found", "Invoice not found");
        }
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <Invoice xmlns="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"
                         xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2"
                         xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2">
                  <cbc:ID>%s</cbc:ID>
                  <cac:InvoicePeriod><cbc:StartDate>%s</cbc:StartDate><cbc:EndDate>%s</cbc:EndDate></cac:InvoicePeriod>
                  <cac:AccountingSupplierParty><cac:Party><cac:PartyTaxScheme>
                    <cbc:CompanyID schemeID="7" schemeName="31">900000000</cbc:CompanyID>
                  </cac:PartyTaxScheme></cac:Party></cac:AccountingSupplierParty>
                </Invoice>
                """.formatted(f.get("name").toString().replace("-", ""), f.get("desde"), f.get("hasta"));
        return ResponseEntity.ok(Map.of("id", id, "cufe", "cufe-simulado", "base64",
                java.util.Base64.getEncoder().encodeToString(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
    }

    private static Map<String, Object> respuesta(Map<String, Object> f) {
        boolean respondio = ((java.time.Instant) f.get("creada")).plusSeconds(SEGUNDOS_DIAN).isBefore(java.time.Instant.now());
        Map<String, Object> stamp = new java.util.HashMap<>();
        if (!respondio) {
            stamp.put("status", "Draft");
        } else if (Boolean.TRUE.equals(f.get("rechazar"))) {
            stamp.put("status", "Rejected");
            stamp.put("errors", "Regla FAK24: la dirección del adquiriente no es válida");
        } else {
            stamp.put("status", "Accepted");
            stamp.put("cufe", "cufe-simulado-" + f.get("id").toString().replace("-", ""));
        }
        return Map.of("id", f.get("id"), "name", f.get("name"), "stamp", stamp);
    }

    private boolean valido(String auth) {
        return auth != null && auth.startsWith("Bearer ") && tokens.containsKey(auth.substring(7));
    }

    private static ResponseEntity<?> error(int status, String codigo, String mensaje) {
        return ResponseEntity.status(status).body(Map.of("Status", status,
                "Errors", List.of(Map.of("Code", codigo, "Message", mensaje, "Params", List.of(), "Detail", ""))));
    }
}
