package com.galeno.muv;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Hidden;

/**
 * API FEV-RIPS de mentira para desarrollo y pruebas E2E (solo con el perfil local; {@code app.sispro.url} apunta aquí).
 * Responde como la central (comprobado el 3 de diciembre de 2026): 200 con {@code login=false} y los errores. Cualquier
 * clave entra salvo si empieza por "mala"; exige la versión {@link #VERSION}.
 *
 * <p>El MUV: valida con un CUV (el SHA-384 del número de factura y la hora) salvo que algún usuario del RIPS tenga un
 * documento que termine en "000" (rechazo en su primera consulta, con la forma del manual v4.3) o en "503" (el
 * Ministerio falla: 503). Exige el token de LoginSISPRO vigente; si no, 401.
 */
@Hidden
@Profile("local")
@RestController
@RequestMapping("/api/v1/dev/sispro")
class SisproSimulado {

    static final String VERSION = "1.4.11";

    @PostMapping("/api/Auth/LoginSISPRO")
    Map<String, Object> login(@RequestBody Map<String, Object> cuerpo) {
        List<String> errores = new ArrayList<>();
        String clave = texto(cuerpo.get("clave"));
        String nit = texto(cuerpo.get("nit"));
        String version = texto(cuerpo.get("appVersion"));
        String numero = cuerpo.get("persona") instanceof Map<?, ?> p && p.get("identificacion") instanceof Map<?, ?> i
                ? texto(i.get("numero")) : "";
        if (nit.isEmpty()) errores.add("The Nit field is required.");
        if (clave.isEmpty()) errores.add("The Clave field is required.");
        if (numero.isEmpty()) errores.add("The Persona field is required.");
        if (version.isEmpty()) errores.add("The AppVersion field is required.");
        if (!errores.isEmpty()) {
            return respuesta(null, errores);
        }
        if (!VERSION.equals(version)) {
            return respuesta(null, List.of("La versión del Mecanismo Único de Validación FEV-RIPS está desactualizada, por favor "
                    + "actualice su versión " + version + " a la versión de producción del Ministerio de Salud: " + VERSION));
        }
        if (clave.startsWith("mala")) {
            return respuesta(null, List.of("Usuario o contraseña incorrectos."));
        }
        long exp = Instant.now().plusSeconds(3600).getEpochSecond();
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String token = b64.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + b64.encodeToString(("{\"nit\":\"" + nit + "\",\"exp\":" + exp + "}").getBytes(StandardCharsets.UTF_8)) + ".simulado";
        return respuesta(token, List.of());
    }

    @PostMapping("/api/PaquetesFevRips/CargarFevRips")
    org.springframework.http.ResponseEntity<Map<String, Object>> cargarFevRips(
            @org.springframework.web.bind.annotation.RequestHeader(name = "Authorization", required = false) String auth,
            @RequestBody Map<String, Object> cuerpo) {
        return validar(auth, cuerpo, true);
    }

    @PostMapping("/api/PaquetesFevRips/CargarRipsSinFactura")
    org.springframework.http.ResponseEntity<Map<String, Object>> cargarSinFactura(
            @org.springframework.web.bind.annotation.RequestHeader(name = "Authorization", required = false) String auth,
            @RequestBody Map<String, Object> cuerpo) {
        return validar(auth, cuerpo, false);
    }

    private org.springframework.http.ResponseEntity<Map<String, Object>> validar(String auth, Map<String, Object> cuerpo,
                                                                                 boolean conFactura) {
        if (!tokenVigente(auth)) {
            return org.springframework.http.ResponseEntity.status(401).build();
        }
        if (!(cuerpo.get("rips") instanceof Map<?, ?> rips)) {
            return org.springframework.http.ResponseEntity.badRequest().body(Map.of("errors", List.of("The rips field is required.")));
        }
        if (conFactura && texto(cuerpo.get("xmlFevFile")).isEmpty()) {
            return org.springframework.http.ResponseEntity.badRequest().body(Map.of("errors", List.of("The xmlFevFile field is required.")));
        }
        String numero = texto(rips.get("numFactura"));
        List<Map<String, Object>> reglas = new ArrayList<>();
        if (rips.get("usuarios") instanceof List<?> usuarios) {
            for (int i = 0; i < usuarios.size(); i++) {
                String doc = usuarios.get(i) instanceof Map<?, ?> u ? texto(u.get("numDocumentoIdentificacion")) : "";
                if (doc.endsWith("503")) {
                    return org.springframework.http.ResponseEntity.status(503).build();
                }
                if (doc.endsWith("000")) {
                    reglas.add(regla("RECHAZADO", "RVC033", "El valor del servicio no corresponde con la tarifa pactada",
                            "usuarios[" + i + "].servicios.consultas[0].vrServicio"));
                }
            }
        }
        reglas.add(regla("NOTIFICACION", "RVC019", "El código de CUPS se puede validar con el diagnóstico principal.",
                "usuarios[0].servicios.consultas[0].codConsulta"));
        boolean valido = reglas.stream().noneMatch(r -> "RECHAZADO".equals(r.get("Clase")));
        Map<String, Object> r = new HashMap<>();
        r.put("ResultState", valido);
        r.put("ProcesoId", (int) (System.currentTimeMillis() % 100000));
        r.put("NumFactura", numero);
        r.put("CodigoUnicoValidacion", valido ? cuv(numero) : "No aplica a paquetes procesados en estado [RECHAZADO]");
        r.put("FechaRadicacion", java.time.OffsetDateTime.now().toString());
        r.put("RutaArchivos", null);
        r.put("ResultadosValidacion", reglas);
        return org.springframework.http.ResponseEntity.status(valido ? 200 : 400).body(r);
    }

    private static Map<String, Object> regla(String clase, String codigo, String descripcion, String ruta) {
        Map<String, Object> m = new HashMap<>();
        m.put("Clase", clase);
        m.put("Codigo", codigo);
        m.put("Descripcion", descripcion);
        m.put("Observaciones", null);
        m.put("PathFuente", ruta);
        m.put("Fuente", "Rips");
        return m;
    }

    private static String cuv(String numero) {
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-384")
                    .digest((numero + Instant.now()).getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(h);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Un token de este simulado ("….simulado") que no ha vencido. */
    private static boolean tokenVigente(String auth) {
        if (auth == null || !auth.startsWith("Bearer ")) {
            return false;
        }
        String[] partes = auth.substring(7).split("\\.");
        if (partes.length != 3 || !"simulado".equals(partes[2])) {
            return false;
        }
        String carga = new String(Base64.getUrlDecoder().decode(partes[1]), StandardCharsets.UTF_8);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"exp\":(\\d+)").matcher(carga);
        return m.find() && Long.parseLong(m.group(1)) > Instant.now().getEpochSecond();
    }

    private static Map<String, Object> respuesta(String token, List<String> errores) {
        Map<String, Object> r = new HashMap<>();
        r.put("token", token);
        r.put("login", token != null);
        r.put("registrado", token != null);
        r.put("errors", errores);
        return r;
    }

    private static String texto(Object o) {
        return o == null ? "" : o.toString().trim();
    }
}
