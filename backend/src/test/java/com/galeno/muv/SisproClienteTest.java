package com.galeno.muv;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

/** Respuestas de LoginSISPRO como las da la API central (comprobado el 3 de diciembre de 2026). */
class SisproClienteTest {

    @Test
    void tomaLaVersionQuePideElMinisterio() {
        assertThat(SisproCliente.versionVigente(List.of("La versión del Mecanismo Único de Validación FEV-RIPS está "
                + "desactualizada, por favor actualice su versión 0.0.1 a la versión de producción del Ministerio de Salud: 1.4.11")))
                .isEqualTo("1.4.11");
        assertThat(SisproCliente.versionVigente(List.of("The Nit field is required."))).isNull();
        assertThat(SisproCliente.versionVigente(List.of())).isNull();
    }

    @Test
    void leeLosErrores() {
        var r = JsonMapper.builder().build().readTree("""
                {"token":null,"login":false,"registrado":false,"errors":["The Nit field is required.","The Clave field is required."]}
                """);
        assertThat(SisproCliente.errores(r)).containsExactly("The Nit field is required.", "The Clave field is required.");
    }

    @Test
    void venceSegunElToken() {
        Instant ahora = Instant.parse("2026-12-03T12:00:00Z");
        long exp = ahora.plusSeconds(3600).getEpochSecond();
        Base64.Encoder b = Base64.getUrlEncoder().withoutPadding();
        String jwt = b.encodeToString("{\"alg\":\"HS256\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + b.encodeToString(("{\"exp\":" + exp + "}").getBytes(StandardCharsets.UTF_8)) + ".firma";
        assertThat(SisproCliente.vencimiento(jwt, ahora)).isEqualTo(ahora.plusSeconds(3600 - 60));
        // Sin exp legible: 50 minutos
        assertThat(SisproCliente.vencimiento("no-es-jwt", ahora)).isEqualTo(ahora.plus(Duration.ofMinutes(50)));
    }

    @Test
    void tipoDeUsuario() {
        assertThat(SisproService.tipoUsuario("900123456", "900123456")).isEqualTo("PIN");
        assertThat(SisproService.tipoUsuario("1020304050", "900123456")).isEqualTo("RE");
    }
}
