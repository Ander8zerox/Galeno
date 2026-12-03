package com.galeno.rips;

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
 * Un envío de un lote al MUV del Ministerio. Nace ENVIANDO; el envío en segundo plano ({@link EnviosMuv}) lo entrega y
 * termina en VALIDADO (con CUV), RECHAZADO (con las reglas) o ERROR (no se pudo entregar). Cada reintento es otro envío.
 */
@Entity
@Table(name = "rips_envios_muv")
class EnvioMuv {

    enum Estado { ENVIANDO, VALIDADO, RECHAZADO, ERROR }

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "lote_id", nullable = false, updatable = false)
    private UUID loteId;

    @Column(nullable = false, updatable = false)
    private int intento;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Estado estado;

    @Column(name = "proxima_accion")
    private Instant proximaAccion;

    @Column(nullable = false)
    private int llamadas;

    @Column(name = "proceso_id")
    private Long procesoId;

    @Column(columnDefinition = "CHAR(96)")
    private String cuv;

    @Column(name = "fecha_radicacion", length = 40)
    private String fechaRadicacion;

    @Column(columnDefinition = "MEDIUMTEXT")
    private String reglas;

    @Column(length = 500)
    private String error;

    @Column(name = "enviado_por", nullable = false, updatable = false)
    private UUID enviadoPor;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private Instant creadoEn;

    @Column(name = "terminado_en")
    private Instant terminadoEn;

    protected EnvioMuv() {
    }

    EnvioMuv(UUID loteId, int intento, UUID enviadoPor) {
        this.loteId = loteId;
        this.intento = intento;
        this.enviadoPor = enviadoPor;
        this.estado = Estado.ENVIANDO;
        this.creadoEn = Instant.now();
        this.proximaAccion = creadoEn;
    }

    void validado(Long procesoId, String cuv, String fecha, String reglas) {
        terminar(Estado.VALIDADO, null);
        this.procesoId = procesoId;
        this.cuv = cuv;
        this.fechaRadicacion = fecha;
        this.reglas = reglas;
    }

    void rechazado(Long procesoId, String fecha, String reglas) {
        terminar(Estado.RECHAZADO, null);
        this.procesoId = procesoId;
        this.fechaRadicacion = fecha;
        this.reglas = reglas;
    }

    void fallido(String mensaje) {
        terminar(Estado.ERROR, mensaje);
    }

    /** Un problema pasajero: se reintenta solo en {@code proxima}. */
    void esperar(String mensaje, Instant proxima) {
        this.error = recortar(mensaje);
        this.proximaAccion = proxima;
    }

    void contarLlamada() {
        this.llamadas++;
    }

    private void terminar(Estado estado, String mensaje) {
        this.estado = estado;
        this.error = recortar(mensaje);
        this.proximaAccion = null;
        this.terminadoEn = Instant.now();
    }

    private static String recortar(String s) {
        return s == null ? null : s.substring(0, Math.min(500, s.length()));
    }

    UUID getId() { return id; }
    UUID getLoteId() { return loteId; }
    int getIntento() { return intento; }
    Estado getEstado() { return estado; }
    int getLlamadas() { return llamadas; }
    Long getProcesoId() { return procesoId; }
    String getCuv() { return cuv; }
    String getFechaRadicacion() { return fechaRadicacion; }
    String getReglas() { return reglas; }
    String getError() { return error; }
    UUID getEnviadoPor() { return enviadoPor; }
    Instant getCreadoEn() { return creadoEn; }
    Instant getTerminadoEn() { return terminadoEn; }
    Instant getProximaAccion() { return proximaAccion; }
}
