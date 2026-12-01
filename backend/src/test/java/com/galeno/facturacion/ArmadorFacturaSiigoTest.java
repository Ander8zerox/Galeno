package com.galeno.facturacion;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.galeno.facturacion.ArmadorFacturaSiigo.ClienteFactura;
import com.galeno.facturacion.ArmadorFacturaSiigo.DetalleFactura;
import com.galeno.facturacion.ArmadorFacturaSiigo.ItemFactura;
import com.galeno.facturacion.ArmadorFacturaSiigo.Preferencias;

import tools.jackson.databind.JsonNode;

class ArmadorFacturaSiigoTest {

    private final ClienteFactura cliente = new ClienteFactura("CC", "1020304050", "Ana María", "Pérez Gómez",
            "Cra. 18 #79A - 42", "11001", "ana@correo.test", "+57 300 600 3344");
    private final DetalleFactura detalle = new DetalleFactura(LocalDate.of(2026, 11, 28), List.of(
            new ItemFactura("890201", "Consulta de primera vez por medicina general", 1, new BigDecimal("80000")),
            new ItemFactura("232102", "Obturación dental con resina", 2, new BigDecimal("42500.50"))));

    @Test
    void facturaParticularDeSalud() {
        JsonNode f = ArmadorFacturaSiigo.factura(new Preferencias(24447, 629, 5636), cliente, detalle,
                LocalDate.of(2026, 11, 30), true);

        assertThat(f.path("document").path("id").asLong()).isEqualTo(24447);
        assertThat(f.path("date").asString()).as("hoy, no la fecha de la atención").isEqualTo("2026-11-30");
        assertThat(f.path("seller").asLong()).isEqualTo(629);
        assertThat(f.path("stamp").path("send").asBoolean()).isTrue();
        assertThat(f.path("mail").path("send").asBoolean()).isTrue();

        JsonNode hc = f.path("healthcare_company");
        assertThat(hc.path("operation_type").asString()).isEqualTo("SS-SinAporte");
        assertThat(hc.path("period_start").asString()).isEqualTo("2026-11-28");
        assertThat(hc.path("period_end").asString()).isEqualTo("2026-11-28");
        assertThat(hc.path("payment_method").asString()).isEqualTo("04");
        assertThat(hc.path("service_plan").asString()).isEqualTo("15");
        assertThat(hc.path("non_contract_invoice_reason").asString()).isEqualTo("07");
        assertThat(hc.has("contract_number")).isFalse();

        assertThat(f.path("items")).hasSize(2);
        assertThat(f.path("items").path(1).path("code").asString()).isEqualTo("232102");
        assertThat(f.path("items").path(1).path("quantity").asInt()).isEqualTo(2);
        assertThat(f.path("items").path(1).path("price").decimalValue()).isEqualByComparingTo("42500.50");
        assertThat(f.path("payments").path(0).path("id").asLong()).isEqualTo(5636);
        assertThat(f.path("payments").path(0).path("value").decimalValue()).as("80000 + 2 × 42500.50").isEqualByComparingTo("165001.00");
    }

    @Test
    void clienteSeCreaDesdeLaFactura() {
        JsonNode c = ArmadorFacturaSiigo.factura(new Preferencias(1, 2, 3), cliente, detalle, LocalDate.now(), false)
                .path("customer");

        assertThat(c.path("person_type").asString()).isEqualTo("Person");
        assertThat(c.path("id_type").asString()).isEqualTo("13");
        assertThat(c.path("identification").asString()).isEqualTo("1020304050");
        assertThat(c.path("name").path(0).asString()).isEqualTo("Ana María");
        assertThat(c.path("name").path(1).asString()).isEqualTo("Pérez Gómez");
        assertThat(c.path("address").path("city").path("country_code").asString()).isEqualTo("Co");
        assertThat(c.path("address").path("city").path("state_code").asString()).isEqualTo("11");
        assertThat(c.path("address").path("city").path("city_code").asString()).isEqualTo("11001");
        assertThat(c.path("phones").path(0).path("number").asString()).as("solo dígitos, los últimos 10").isEqualTo("3006003344");
        assertThat(c.path("contacts").path(0).path("email").asString()).isEqualTo("ana@correo.test");
    }

    @Test
    void sinCorreoNoSeEnviaPorCorreo() {
        var sinCorreo = new ClienteFactura("CC", "1", "A", null, "Calle 1", "05001", null, null);
        JsonNode f = ArmadorFacturaSiigo.factura(new Preferencias(1, 2, 3), sinCorreo, detalle, LocalDate.now(), true);

        assertThat(f.path("mail").path("send").asBoolean()).isFalse();
        assertThat(f.path("customer").has("phones")).isFalse();
        assertThat(f.path("customer").path("address").path("city").path("state_code").asString()).isEqualTo("05");
    }

    @Test
    void erroresDelCliente() {
        assertThat(ArmadorFacturaSiigo.errores(cliente)).isEmpty();
        assertThat(ArmadorFacturaSiigo.errores(new ClienteFactura("MS", "123", "Bebé", null, "Calle 1", "11001", null, null)))
                .anyMatch(e -> e.contains("responsable"));
        assertThat(ArmadorFacturaSiigo.errores(new ClienteFactura("CC", "10.203", "A", null, null, "110", "no-es-correo", null)))
                .anyMatch(e -> e.contains("letras y números"))
                .anyMatch(e -> e.contains("dirección"))
                .anyMatch(e -> e.contains("municipio"))
                .anyMatch(e -> e.contains("correo"));
        assertThat(ArmadorFacturaSiigo.errores(new ClienteFactura("RC", "12", "A", null, "Calle 1", "11001", null, null)))
                .anyMatch(e -> e.contains("registro civil"));
    }

    @Test
    void laLlaveDeIdempotenciaTiene32CaracteresYCambiaConElIntento() {
        FacturaElectronica f = new FacturaElectronica(UUID.randomUUID(), UUID.randomUUID(), BigDecimal.TEN, "{}", "{}",
                false, UUID.randomUUID());
        ReflectionTestUtils.setField(f, "id", UUID.fromString("019abcde-1234-7abc-8def-0123456789ab"));

        String primera = f.llave();
        assertThat(primera).hasSize(32).matches("[0-9a-f]+").endsWith("001");
        assertThat(f.llave()).isEqualTo(primera);

        f.fallida("Siigo no aceptó");
        f.reintentar();
        assertThat(f.llave()).hasSize(32).endsWith("002").isNotEqualTo(primera);
    }
}
