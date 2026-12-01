package com.galeno.facturacion;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Arma el cuerpo de {@code POST /v1/invoices} de Siigo para una factura particular de salud (sin copago ni cuota
 * moderadora): SS-SinAporte, cobertura 15 (particular), por evento (04) y sin contrato por ser paciente particular
 * (07). El cliente se crea en Siigo en la misma llamada si no existe. Sin estado: se prueba solo.
 */
final class ArmadorFacturaSiigo {

    /** Tipo de documento de Galenum (RIPS) → {@code id_type} de Siigo. Los que Siigo no recibe no están. */
    static final Map<String, String> TIPOS_DOCUMENTO = Map.ofEntries(
            Map.entry("CC", "13"), Map.entry("TI", "12"), Map.entry("RC", "11"), Map.entry("CE", "22"),
            Map.entry("PA", "41"), Map.entry("PE", "47"), Map.entry("PT", "48"), Map.entry("SC", "89"),
            Map.entry("DE", "42"));

    private ArmadorFacturaSiigo() {
    }

    /** Lo que Siigo pide del cliente (se crea en Siigo si no existe). {@code municipio}: código DANE de 5 dígitos. */
    record ClienteFactura(String tipoDocumento, String numeroDocumento, String nombres, String apellidos,
                          String direccion, String municipio, String correo, String telefono) {
    }

    record ItemFactura(String codigoCups, String descripcion, int cantidad, BigDecimal valorUnitario) {

        BigDecimal total() {
            return valorUnitario.multiply(BigDecimal.valueOf(cantidad)).setScale(2, RoundingMode.HALF_UP);
        }
    }

    /** Lo facturado: la fecha de la atención (el período de la factura de salud) y los procedimientos con valor. */
    record DetalleFactura(LocalDate fechaAtencion, List<ItemFactura> items) {

        BigDecimal total() {
            return items.stream().map(ItemFactura::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    /** Lo elegido en la conexión. */
    record Preferencias(long comprobanteId, long vendedorId, long formaPagoId) {
    }

    /** Los errores del cliente que Siigo rechazaría, en español (vacío: está bien). */
    static List<String> errores(ClienteFactura c) {
        List<String> e = new ArrayList<>();
        if (c.tipoDocumento() == null || !TIPOS_DOCUMENTO.containsKey(c.tipoDocumento())) {
            e.add("Siigo no recibe el tipo de documento " + c.tipoDocumento()
                    + ": facture a nombre del responsable (con cédula, tarjeta de identidad u otro documento)");
        }
        if (vacio(c.numeroDocumento()) || !c.numeroDocumento().strip().matches("[A-Za-z0-9]{1,20}")) {
            e.add("El número de documento lleva solo letras y números, hasta 20");
        } else if ("RC".equals(c.tipoDocumento()) && !c.numeroDocumento().strip().matches("\\d{3,13}")) {
            e.add("El registro civil lleva solo números, de 3 a 13 dígitos");
        }
        if (vacio(c.nombres())) {
            e.add("Faltan los nombres");
        }
        if (vacio(c.direccion())) {
            e.add("Falta la dirección: Siigo la exige para crear el cliente");
        }
        if (c.municipio() == null || !c.municipio().matches("\\d{5}")) {
            e.add("Falta el municipio de la dirección");
        }
        if (!vacio(c.correo()) && !c.correo().strip().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            e.add("El correo no es válido");
        }
        return e;
    }

    static ObjectNode factura(Preferencias p, ClienteFactura c, DetalleFactura d, LocalDate hoy, boolean enviarCorreo) {
        var json = SiigoCliente.json();
        ObjectNode f = json.createObjectNode();
        f.putObject("document").put("id", p.comprobanteId());
        f.put("date", hoy.toString()); // la factura electrónica no puede tener fecha anterior a hoy
        f.set("customer", cliente(c));
        f.put("seller", p.vendedorId());
        f.putObject("stamp").put("send", true);
        f.putObject("mail").put("send", enviarCorreo && !vacio(c.correo()));
        f.put("observations", "Atención del " + d.fechaAtencion() + ". Emitida desde Galenum.");
        ArrayNode items = f.putArray("items");
        for (ItemFactura i : d.items()) {
            items.addObject()
                    .put("code", i.codigoCups())
                    .put("description", recortar(i.descripcion() == null ? i.codigoCups() : i.descripcion(), 400))
                    .put("quantity", i.cantidad())
                    .put("price", i.valorUnitario().setScale(2, RoundingMode.HALF_UP));
        }
        f.putArray("payments").addObject()
                .put("id", p.formaPagoId())
                .put("value", d.total())
                .put("due_date", hoy.toString());
        f.putObject("healthcare_company")
                .put("operation_type", "SS-SinAporte")
                .put("period_start", d.fechaAtencion().toString())
                .put("period_end", d.fechaAtencion().toString())
                .put("payment_method", "04")             // por evento
                .put("service_plan", "15")               // particular
                .put("non_contract_invoice_reason", "07"); // atención a paciente particular
        return f;
    }

    private static ObjectNode cliente(ClienteFactura c) {
        var json = SiigoCliente.json();
        ObjectNode n = json.createObjectNode()
                .put("person_type", "Person")
                .put("id_type", TIPOS_DOCUMENTO.get(c.tipoDocumento()))
                .put("identification", c.numeroDocumento().strip())
                .put("branch_office", 0);
        n.putArray("name").add(recortar(c.nombres().strip(), 100)).add(recortar(vacio(c.apellidos()) ? "" : c.apellidos().strip(), 100));
        n.putObject("address")
                .put("address", recortar(c.direccion().strip(), 256))
                .putObject("city")
                .put("country_code", "Co")
                .put("state_code", c.municipio().substring(0, 2))
                .put("city_code", c.municipio());
        String telefono = c.telefono() == null ? "" : c.telefono().replaceAll("\\D", "");
        if (!telefono.isEmpty()) {
            n.putArray("phones").addObject().put("number", telefono.substring(Math.max(0, telefono.length() - 10)));
        }
        ObjectNode contacto = n.putArray("contacts").addObject()
                .put("first_name", recortar(c.nombres().strip(), 50))
                .put("last_name", recortar(vacio(c.apellidos()) ? "" : c.apellidos().strip(), 50));
        if (!vacio(c.correo())) {
            contacto.put("email", c.correo().strip());
        }
        return n;
    }

    private static boolean vacio(String s) {
        return s == null || s.isBlank();
    }

    private static String recortar(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
