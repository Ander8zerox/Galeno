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
