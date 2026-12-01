package com.galeno.facturacion;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Arma el cuerpo de {@code POST /v1/invoices} de Siigo para una factura de salud sin aportes (SS-SinAporte): la
 * particular de una atención (cliente = el paciente, que se crea en Siigo si no existe) o la de un lote de RIPS
 * (cliente = la EPS o el convenio por su NIT, que ya debe existir en Siigo). Sin estado: se prueba solo.
 */
final class ArmadorFacturaSiigo {

    /** Tipo de documento de Galenum (RIPS) → {@code id_type} de Siigo. Los que Siigo no recibe no están. */
    static final Map<String, String> TIPOS_DOCUMENTO = Map.ofEntries(
            Map.entry("CC", "13"), Map.entry("TI", "12"), Map.entry("RC", "11"), Map.entry("CE", "22"),
            Map.entry("PA", "41"), Map.entry("PE", "47"), Map.entry("PT", "48"), Map.entry("SC", "89"),
            Map.entry("DE", "42"), Map.entry(ArmadorFacturaSiigo.NIT, "31"));
    /** El cliente es una empresa (la EPS o el convenio), por su NIT sin dígito de verificación. */
    static final String NIT = "NI";
    /** Tipos de usuario RIPS del régimen contributivo y del subsidiado (cobertura 01 → plan 16 o 17 de Siigo). */
    static final Set<String> CONTRIBUTIVO = Set.of("01", "02", "03");
    static final Set<String> SUBSIDIADO = Set.of("04");

    private ArmadorFacturaSiigo() {
    }

    /** Lo que Siigo pide del cliente. {@code municipio}: código DANE de 5 dígitos. */
    record ClienteFactura(String tipoDocumento, String numeroDocumento, String nombres, String apellidos,
                          String direccion, String municipio, String correo, String telefono) {

        boolean empresa() {
            return NIT.equals(tipoDocumento);
        }
    }

    record ItemFactura(String codigoCups, String descripcion, int cantidad, BigDecimal valorUnitario) {

        BigDecimal total() {
            return valorUnitario.multiply(BigDecimal.valueOf(cantidad)).setScale(2, RoundingMode.HALF_UP);
        }
    }

    /**
     * Lo facturado: el período (la fecha de la atención, o el del lote) y los servicios. {@code salud}: los campos
     * del sector salud; {@code null} en las facturas guardadas antes del lote, que son particulares.
     */
    record DetalleFactura(LocalDate fechaAtencion, List<ItemFactura> items, Salud salud) {

        DetalleFactura(LocalDate fechaAtencion, List<ItemFactura> items) {
            this(fechaAtencion, items, null);
        }

        BigDecimal total() {
            return items.stream().map(ItemFactura::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        Salud saludOParticular() {
            return salud != null ? salud : Salud.particular(fechaAtencion);
        }
    }

    /**
     * Los campos de {@code healthcare_company} de una factura SS-SinAporte. Con contrato no van póliza ni motivo sin
     * contrato; sin contrato, el motivo es obligatorio.
     */
    record Salud(LocalDate desde, LocalDate hasta, String modalidadPago, String plan, String contrato, String poliza,
                 String motivoSinContrato) {

        /** Particular: por evento (04), cobertura 15, sin contrato por ser paciente particular (07). */
        static Salud particular(LocalDate fecha) {
            return new Salud(fecha, fecha, "04", "15", null, null, "07");
        }
    }

    /** Lo elegido en la conexión. */
    record Preferencias(long comprobanteId, long vendedorId, long formaPagoId) {
    }

    /** Los errores del cliente persona que Siigo rechazaría, en español (vacío: está bien). */
    static List<String> errores(ClienteFactura c) {
        List<String> e = new ArrayList<>();
        if (c.tipoDocumento() == null || !TIPOS_DOCUMENTO.containsKey(c.tipoDocumento()) || c.empresa()) {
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

    /**
     * El plan de Siigo ({@code service_plan}) de la cobertura RIPS del pagador. Son los mismos códigos del 02 al 15;
     * la 01 (plan de beneficios con UPC) se parte en 16 contributivo y 17 subsidiado según el tipo de usuario.
     *
     * @return {@code null} con el motivo en {@code motivo[0]} si no se puede
     */
    static String plan(String cobertura, Set<String> tiposUsuario, String[] motivo) {
        if (cobertura == null || !cobertura.matches("\\d{2}")) {
            motivo[0] = "El pagador no tiene cobertura: complétela en RIPS > Pagadores";
            return null;
        }
        if (!"01".equals(cobertura)) {
            int c = Integer.parseInt(cobertura);
            if (c < 2 || c > 15) {
                motivo[0] = "La cobertura " + cobertura + " del pagador no está en la factura de salud";
                return null;
            }
            return cobertura;
        }
        if (!tiposUsuario.isEmpty() && CONTRIBUTIVO.containsAll(tiposUsuario)) {
            return "16";
        }
        if (!tiposUsuario.isEmpty() && SUBSIDIADO.containsAll(tiposUsuario)) {
            return "17";
        }
        motivo[0] = tiposUsuario.isEmpty()
                ? "Los pacientes del lote no tienen tipo de usuario: complételo en sus datos RIPS (contributivo o subsidiado)"
                : "El lote mezcla pacientes del régimen contributivo y del subsidiado (o de otro tipo): la factura va por "
                        + "régimen, separe el lote";
        return null;
    }

    static ObjectNode factura(Preferencias p, ClienteFactura c, DetalleFactura d, LocalDate hoy, boolean enviarCorreo) {
        var json = SiigoCliente.json();
        Salud s = d.saludOParticular();
        ObjectNode f = json.createObjectNode();
        f.putObject("document").put("id", p.comprobanteId());
        f.put("date", hoy.toString()); // la factura electrónica no puede tener fecha anterior a hoy
        f.set("customer", cliente(c));
        f.put("seller", p.vendedorId());
        f.putObject("stamp").put("send", true);
        f.putObject("mail").put("send", enviarCorreo && !vacio(c.correo()));
        f.put("observations", s.desde().equals(s.hasta())
                ? "Atención del " + s.desde() + ". Emitida desde Galenum."
                : "Servicios del " + s.desde() + " al " + s.hasta() + ". Emitida desde Galenum.");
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
        ObjectNode hc = f.putObject("healthcare_company")
                .put("operation_type", "SS-SinAporte")
                .put("period_start", s.desde().toString())
                .put("period_end", s.hasta().toString())
                .put("payment_method", s.modalidadPago())
                .put("service_plan", s.plan());
        // Con contrato no van la póliza ni el motivo sin contrato (Siigo los rechaza aunque vayan vacíos)
        if (!vacio(s.contrato())) {
            hc.put("contract_number", s.contrato());
        } else {
            if (!vacio(s.poliza())) {
                hc.put("policy_number", s.poliza());
            }
            hc.put("non_contract_invoice_reason", s.motivoSinContrato());
        }
        return f;
    }

    private static ObjectNode cliente(ClienteFactura c) {
        var json = SiigoCliente.json();
        ObjectNode n = json.createObjectNode();
        if (c.empresa()) {
            // La EPS o el convenio ya es cliente en Siigo Nube: basta su NIT (sin dirección no se puede crear)
            n.put("identification", c.numeroDocumento().strip()).put("branch_office", 0);
            return n;
        }
        n.put("person_type", "Person")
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

    static boolean vacio(String s) {
        return s == null || s.isBlank();
    }

    private static String recortar(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
