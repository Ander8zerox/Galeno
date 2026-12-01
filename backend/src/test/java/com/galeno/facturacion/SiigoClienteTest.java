package com.galeno.facturacion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.galeno.facturacion.SiigoCliente.SiigoException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** Contra un Siigo de mentira: lo que importa es qué se envía (encabezados, cuerpo) y cómo se leen las respuestas. */
class SiigoClienteTest {

    private HttpServer servidor;
    private SiigoCliente cliente;
    /** Ruta con consulta → [código, cuerpo]. */
    private final Map<String, Object[]> respuestas = new ConcurrentHashMap<>();
    private final List<HttpExchange> recibidas = new CopyOnWriteArrayList<>();
    private final List<String> cuerpos = new CopyOnWriteArrayList<>();

    @BeforeEach
    void iniciar() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/", this::responder);
        servidor.start();
        cliente = new SiigoCliente("http://127.0.0.1:" + servidor.getAddress().getPort(), "Galenum", Duration.ofSeconds(5));
    }

    @AfterEach
    void detener() {
        servidor.stop(0);
    }

    private void responder(HttpExchange ex) throws IOException {
        recibidas.add(ex);
        cuerpos.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        Object[] r = respuestas.getOrDefault(ex.getRequestURI().toString(), new Object[] {404, ""});
        byte[] cuerpo = ((String) r[1]).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders((int) r[0], cuerpo.length == 0 ? -1 : cuerpo.length);
        if (cuerpo.length > 0) {
            ex.getResponseBody().write(cuerpo);
        }
        ex.close();
    }

    @Test
    void autenticaConPartnerIdYDevuelveElEncabezadoCompleto() {
        respuestas.put("/auth", new Object[] {201,
                "{\"access_token\":\"eyJ.abc\",\"expires_in\":86400,\"token_type\":\"Bearer\",\"scope\":\"Siigo API\"}"});

        SiigoCliente.Token token = cliente.autenticar("api@consultorio.test", "clave");

        assertThat(token.autorizacion()).isEqualTo("Bearer eyJ.abc");
        assertThat(token.vence()).isBetween(Instant.now().plusSeconds(86_000), Instant.now().plusSeconds(86_400));
        HttpExchange ex = recibidas.getFirst();
        assertThat(ex.getRequestMethod()).isEqualTo("POST");
        assertThat(ex.getRequestHeaders().getFirst("Partner-Id")).isEqualTo("Galenum");
        assertThat(ex.getRequestHeaders().getFirst("Content-Type")).isEqualTo("application/json");
        assertThat(cuerpos.getFirst()).contains("\"username\":\"api@consultorio.test\"").contains("\"access_key\":\"clave\"");
    }

    @Test
    void credencialesRechazadasDanUnMensajeClaroSinDatosDeLaPeticion() {
        respuestas.put("/auth", new Object[] {401,
                "{\"Status\":401,\"Errors\":[{\"Code\":\"unauthorized\",\"Message\":\"Invalid credentials\"}]}"});

        assertThatThrownBy(() -> cliente.autenticar("api@consultorio.test", "clave-secreta"))
                .isInstanceOf(SiigoException.class)
                .hasMessageContaining("no aceptó el usuario o la clave")
                .hasMessageNotContaining("clave-secreta")
                .satisfies(e -> assertThat(((SiigoException) e).accesoRechazado()).isTrue());
    }

    @Test
    void leeLosTiposDeFacturaYMarcaLosElectronicos() {
        respuestas.put("/v1/document-types?type=FV", new Object[] {200, """
                [{"id":1,"code":"1","name":"Factura","type":"FV","active":true,"electronic_type":"NoElectronic","prefix":"FV-1"},
                 {"id":2,"code":"2","name":"Salud","type":"FV","active":true,"electronic_type":"ElectronicInvoice","prefix":"FES"}]
                """});

        var lista = cliente.comprobantes("Bearer t");

        assertThat(lista).extracting(SiigoCliente.Comprobante::nombre, SiigoCliente.Comprobante::electronico)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Factura", false), org.assertj.core.groups.Tuple.tuple("Salud", true));
        assertThat(recibidas.getFirst().getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer t");
        assertThat(recibidas.getFirst().getRequestHeaders().getFirst("Partner-Id")).isEqualTo("Galenum");
    }

    @Test
    void recorreLasPaginasDeUsuarios() {
        StringBuilder pagina1 = new StringBuilder("{\"pagination\":{\"page\":1,\"page_size\":100,\"total_results\":101},\"results\":[");
        for (int i = 1; i <= 100; i++) {
            pagina1.append(i > 1 ? "," : "").append("{\"id\":").append(i)
                    .append(",\"first_name\":\"N").append(i).append("\",\"last_name\":\"A\",\"active\":true}");
        }
        respuestas.put("/v1/users?page=1&page_size=100", new Object[] {200, pagina1.append("]}").toString()});
        respuestas.put("/v1/users?page=2&page_size=100", new Object[] {200,
                "{\"pagination\":{\"page\":2,\"page_size\":100,\"total_results\":101},\"results\":[{\"id\":101,\"username\":\"solo-usuario\",\"active\":false}]}"});

        var lista = cliente.vendedores("Bearer t");

        assertThat(lista).hasSize(101);
        assertThat(lista.getFirst().nombre()).isEqualTo("N1 A");
        assertThat(lista.getLast().nombre()).as("sin nombre, el usuario").isEqualTo("solo-usuario");
        assertThat(lista.getLast().activo()).isFalse();
        assertThat(recibidas).hasSize(2);
    }

    @Test
    void leeLasFormasDePagoDeLaFactura() {
        respuestas.put("/v1/payment-types?document_type=FV", new Object[] {200,
                "[{\"id\":5636,\"name\":\"Crédito\",\"type\":\"Cartera\",\"active\":true,\"due_date\":true}]"});

        assertThat(cliente.formasPago("Bearer t")).containsExactly(new SiigoCliente.FormaPago(5636, "Crédito", "Cartera", true));
    }

    @Test
    void erroresDeSiigoYDeLaRed() {
        respuestas.put("/v1/payment-types?document_type=FV", new Object[] {429, ""});
        assertThatThrownBy(() -> cliente.formasPago("Bearer t")).hasMessageContaining("limita las consultas");

        respuestas.put("/v1/payment-types?document_type=FV", new Object[] {400,
                "{\"Status\":400,\"Errors\":[{\"Code\":\"invalid_payment\",\"Message\":\"Payment type invalid\"}]}"});
        assertThatThrownBy(() -> cliente.formasPago("Bearer t")).hasMessage("Siigo respondió: Payment type invalid (invalid_payment)");

        servidor.stop(0);
        assertThatThrownBy(() -> cliente.formasPago("Bearer t")).isInstanceOf(SiigoException.class)
                .hasMessageContaining("no respondió")
                .satisfies(e -> assertThat(((SiigoException) e).status()).isZero());
    }

    @Test
    void creaLaFacturaConLlaveDeIdempotenciaYLeeElEstado() {
        respuestas.put("/v1/invoices", new Object[] {201,
                "{\"id\":\"abc-1\",\"name\":\"FES-12\",\"stamp\":{\"status\":\"Draft\",\"cufe\":null,\"errors\":null}}"});
        var cuerpo = SiigoCliente.json().createObjectNode().put("date", "2026-11-30");

        var r = cliente.crearFactura("Bearer t", cuerpo, "llave32");

        assertThat(r.id()).isEqualTo("abc-1");
        assertThat(r.nombre()).isEqualTo("FES-12");
        assertThat(r.aceptada()).isFalse();
        assertThat(r.rechazada()).isFalse();
        assertThat(recibidas.getFirst().getRequestHeaders().getFirst("Idempotency-Key")).isEqualTo("llave32");
        assertThat(cuerpos.getFirst()).contains("\"date\":\"2026-11-30\"");
    }

    @Test
    void consultaAceptadaYRechazada() {
        respuestas.put("/v1/invoices/abc-1", new Object[] {200,
                "{\"id\":\"abc-1\",\"name\":\"FES-12\",\"stamp\":{\"status\":\"Accepted\",\"cufe\":\"cufe123\"}}"});
        respuestas.put("/v1/invoices/abc-2", new Object[] {200,
                "{\"id\":\"abc-2\",\"name\":\"FES-13\",\"stamp\":{\"status\":\"Rejected\",\"errors\":[\"Regla FAK24\"]}}"});

        var aceptada = cliente.consultarFactura("Bearer t", "abc-1");
        var rechazada = cliente.consultarFactura("Bearer t", "abc-2");

        assertThat(aceptada.aceptada()).isTrue();
        assertThat(aceptada.cufe()).isEqualTo("cufe123");
        assertThat(rechazada.rechazada()).isTrue();
        assertThat(rechazada.errores()).contains("FAK24");
    }

    @Test
    void productosYPdf() {
        respuestas.put("/v1/products?code=890201", new Object[] {200,
                "{\"pagination\":{\"total_results\":1},\"results\":[{\"id\":\"p1\",\"code\":\"890201\"}]}"});
        respuestas.put("/v1/products?code=232102", new Object[] {200, "{\"pagination\":{\"total_results\":0},\"results\":[]}"});
        respuestas.put("/v1/products", new Object[] {201, "{\"id\":\"p2\",\"code\":\"232102\"}"});
        respuestas.put("/v1/invoices/abc-1/pdf", new Object[] {200, "{\"id\":\"abc-1\",\"base64\":\"JVBERi0xLjQ=\"}"});

        assertThat(cliente.productoExiste("Bearer t", "890201")).isTrue();
        assertThat(cliente.productoExiste("Bearer t", "232102")).isFalse();
        cliente.crearServicio("Bearer t", "232102", "Obturación dental con resina", 1253);
        assertThat(cuerpos.get(2)).contains("\"account_group\":1253").contains("\"type\":\"Service\"")
                .contains("\"tax_classification\":\"Excluded\"").contains("\"code\":\"232102\"");
        assertThat(new String(cliente.pdfFactura("Bearer t", "abc-1"), StandardCharsets.US_ASCII)).isEqualTo("%PDF-1.4");
    }

    @Test
    void partnerIdInvalidoNoArranca() {
        assertThatThrownBy(() -> new SiigoCliente("http://x", "Galenum Salud", Duration.ofSeconds(1)))
                .isInstanceOf(IllegalStateException.class);
    }
}
