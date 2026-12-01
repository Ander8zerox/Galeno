package com.galeno.facturacion;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.TenantId;
import org.hibernate.annotations.UuidGenerator;

/**
 * Una factura electrónica emitida en Siigo desde Galenum. Se crea "Enviando" y la manda un trabajo en segundo plano
 * ({@link EnvioFacturas}): Siigo puede tardar hasta 120 s y CloudFront corta a los 30. Lo enviado (cliente e ítems)
 * queda tal cual en {@code cliente} y {@code detalle}.
 */
@Entity
@Table(name = "facturas_electronicas")
class FacturaElectronica {

    enum Estado {
        /** En cola: el trabajo en segundo plano la crea en Siigo. */
        ENVIANDO,
        /** Creada en Siigo, esperando la respuesta de la DIAN (el CUFE). */
        EN_DIAN,
        ACEPTADA,
        /** La DIAN la rechazó: se corrige y reenvía desde Siigo Nube. */
        RECHAZADA,
        /** Siigo no la creó (datos que no acepta, credenciales…): se puede reintentar. */
        ERROR;

        boolean vigente() {
            return this == ENVIANDO || this == EN_DIAN || this == ACEPTADA;
        }
    }

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    /** La de una atención (particular); {@code null} en la de un lote. */
    @Column(name = "atencion_id", updatable = false)
    private UUID atencionId;

    @Column(name = "paciente_id", updatable = false)
    private UUID pacienteId;

    /** La de un lote de RIPS (a la EPS o al convenio); {@code null} en la de una atención. */
    @Column(name = "lote_id", updatable = false)
    private UUID loteId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Estado estado;

    @Column(nullable = false, precision = 14, scale = 2, updatable = false)
    private BigDecimal total;

    @Column(nullable = false, columnDefinition = "TEXT", updatable = false)
    private String cliente;

    @Column(nullable = false, columnDefinition = "TEXT", updatable = false)
    private String detalle;

    @Column(name = "enviar_correo", nullable = false, updatable = false)
    private boolean enviarCorreo;

    @Column(nullable = false)
    private int intento;

    @Column(nullable = false)
    private int llamadas;

    @Column(name = "proxima_accion")
    private Instant proximaAccion;

    @Column(name = "siigo_id", length = 40)
    private String siigoId;

    @Column(length = 40)
    private String numero;

    @Column(length = 120)
    private String cufe;

    @Column(length = 1000)
    private String error;

    @Column(name = "enviada_en")
    private Instant enviadaEn;

    @Column(name = "aceptada_en")
    private Instant aceptadaEn;

    @Column(name = "creada_por", nullable = false, updatable = false)
    private UUID creadaPor;

    @Column(name = "creada_en", nullable = false, updatable = false)
    private Instant creadaEn;

    @Column(name = "actualizada_en", nullable = false)
    private Instant actualizadaEn;

    protected FacturaElectronica() {
    }

    FacturaElectronica(UUID atencionId, UUID pacienteId, BigDecimal total, String cliente, String detalle,
                       boolean enviarCorreo, UUID creadaPor) {
        this.atencionId = atencionId;
        this.pacienteId = pacienteId;
        this.total = total;
        this.cliente = cliente;
        this.detalle = detalle;
        this.enviarCorreo = enviarCorreo;
        this.creadaPor = creadaPor;
        this.estado = Estado.ENVIANDO;
        this.intento = 1;
        this.creadaEn = Instant.now();
        this.actualizadaEn = creadaEn;
        this.proximaAccion = creadaEn;
    }

    /** La de un lote de RIPS. */
    static FacturaElectronica delLote(UUID loteId, BigDecimal total, String cliente, String detalle, UUID creadaPor) {
        FacturaElectronica f = new FacturaElectronica(null, null, total, cliente, detalle, false, creadaPor);
        f.loteId = loteId;
        return f;
    }

    /** Aceptada, pero no se pudo cargar su XML en el lote: el aviso queda a la vista (sigue aceptada). */
    void avisar(String mensaje) {
        this.error = recortar(mensaje);
        this.actualizadaEn = Instant.now();
    }

    /**
     * La {@code Idempotency-Key} de Siigo (máximo 32 caracteres): el id sin guiones con el intento al final. Los
     * reenvíos del mismo intento (sin respuesta, Siigo caído) usan la misma llave y no crean otra factura.
     */
    String llave() {
        return id.toString().replace("-", "").substring(0, 29) + String.format("%03d", intento % 1000);
    }

    /** Siigo la creó. */
    void creada(String siigoId, String numero, Instant proxima) {
        this.siigoId = siigoId;
        this.numero = numero;
        this.estado = Estado.EN_DIAN;
        this.enviadaEn = Instant.now();
        this.llamadas = 0;
        this.error = null;
        programar(proxima);
    }

    void aceptada(String numero, String cufe) {
        if (numero != null) {
            this.numero = numero;
        }
        this.cufe = cufe;
        this.estado = Estado.ACEPTADA;
        this.aceptadaEn = Instant.now();
        this.error = null;
        programar(null);
    }

    void rechazada(String numero, String errores) {
        if (numero != null) {
            this.numero = numero;
        }
        this.estado = Estado.RECHAZADA;
        this.error = recortar(errores == null ? "La DIAN rechazó la factura: revísela y reenvíela desde Siigo Nube." : errores);
        programar(null);
    }

    /** Siigo no la creó y no vale la pena reintentar solos. */
    void fallida(String mensaje) {
        this.estado = Estado.ERROR;
        this.error = recortar(mensaje);
        programar(null);
    }

    /** Problema pasajero (sin respuesta, Siigo caído o límite): se vuelve a intentar más tarde, igual. */
    void esperar(String mensaje, Instant proxima) {
        this.llamadas++;
        this.error = recortar(mensaje);
        programar(proxima);
    }

    /** Siigo no confirma la respuesta de la DIAN: se deja de preguntar (queda "En la DIAN" con el aviso). */
    void sinRespuestaDeLaDian(String mensaje) {
        this.error = recortar(mensaje);
        programar(null);
    }

    /** Otra vez a la cola con una llave nueva (después de corregir lo que Siigo no aceptó). */
    void reintentar() {
        this.estado = Estado.ENVIANDO;
        this.intento++;
        this.llamadas = 0;
        this.error = null;
        programar(Instant.now());
    }

    void programar(Instant proxima) {
        this.proximaAccion = proxima;
        this.actualizadaEn = Instant.now();
    }

    private static String recortar(String s) {
        return s == null ? null : s.substring(0, Math.min(1000, s.length()));
    }

    UUID getId() { return id; }
    UUID getTenantId() { return tenantId; }
    UUID getAtencionId() { return atencionId; }
    UUID getLoteId() { return loteId; }
    UUID getPacienteId() { return pacienteId; }
    Estado getEstado() { return estado; }
    BigDecimal getTotal() { return total; }
    String getCliente() { return cliente; }
    String getDetalle() { return detalle; }
    boolean isEnviarCorreo() { return enviarCorreo; }
    int getIntento() { return intento; }
    int getLlamadas() { return llamadas; }
    Instant getProximaAccion() { return proximaAccion; }
    String getSiigoId() { return siigoId; }
    String getNumero() { return numero; }
    String getCufe() { return cufe; }
    String getError() { return error; }
    Instant getEnviadaEn() { return enviadaEn; }
    Instant getAceptadaEn() { return aceptadaEn; }
    Instant getCreadaEn() { return creadaEn; }
}
