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

    private boolean valido(String auth) {
        return auth != null && auth.startsWith("Bearer ") && tokens.containsKey(auth.substring(7));
    }

    private static ResponseEntity<?> error(int status, String codigo, String mensaje) {
        return ResponseEntity.status(status).body(Map.of("Status", status,
                "Errors", List.of(Map.of("Code", codigo, "Message", mensaje, "Params", List.of(), "Detail", ""))));
    }
}
