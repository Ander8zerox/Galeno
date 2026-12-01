package com.galeno.facturacion;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.TenantId;
import org.hibernate.annotations.UuidGenerator;

/**
 * La cuenta de Siigo Nube del consultorio: credenciales de la API (la clave y el token, cifrados) y lo que se usa en
 * cada factura (el tipo de factura de salud, el vendedor y la forma de pago). Una por consultorio.
 */
@Entity
@Table(name = "siigo_conexiones")
class SiigoConexion {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(nullable = false, length = 120)
    private String usuario;

    @Column(name = "clave_cifrada", nullable = false, length = 600)
    private String claveCifrada;

    @Column(name = "token_cifrado", columnDefinition = "TEXT")
    private String tokenCifrado;

    @Column(name = "token_vence")
    private Instant tokenVence;

    @Column(name = "comprobante_id")
    private Long comprobanteId;

    @Column(name = "comprobante_nombre", length = 160)
    private String comprobanteNombre;

    @Column(name = "vendedor_id")
    private Long vendedorId;

    @Column(name = "vendedor_nombre", length = 160)
    private String vendedorNombre;

    @Column(name = "forma_pago_id")
    private Long formaPagoId;

    @Column(name = "forma_pago_nombre", length = 160)
    private String formaPagoNombre;

    @Column(name = "verificada_en")
    private Instant verificadaEn;

    @Column(name = "ultimo_error", length = 500)
    private String ultimoError;

    @Column(name = "actualizado_en", nullable = false)
    private Instant actualizadoEn;

    protected SiigoConexion() {
    }

    SiigoConexion(String usuario, String claveCifrada) {
        credenciales(usuario, claveCifrada);
    }

    /** Credenciales nuevas: el token anterior ya no sirve. */
    void credenciales(String usuario, String claveCifrada) {
        this.usuario = usuario;
        this.claveCifrada = claveCifrada;
        this.tokenCifrado = null;
        this.tokenVence = null;
        this.verificadaEn = null;
        this.actualizadoEn = Instant.now();
    }

    void token(String tokenCifrado, Instant vence) {
        this.tokenCifrado = tokenCifrado;
        this.tokenVence = vence;
        this.verificadaEn = Instant.now();
        this.ultimoError = null;
    }

    void olvidarToken() {
        this.tokenCifrado = null;
        this.tokenVence = null;
    }

    void error(String mensaje) {
        this.ultimoError = mensaje == null ? null : mensaje.substring(0, Math.min(500, mensaje.length()));
    }

    void preferencias(Long comprobanteId, String comprobanteNombre, Long vendedorId, String vendedorNombre,
                      Long formaPagoId, String formaPagoNombre) {
        this.comprobanteId = comprobanteId;
        this.comprobanteNombre = comprobanteNombre;
        this.vendedorId = vendedorId;
        this.vendedorNombre = vendedorNombre;
        this.formaPagoId = formaPagoId;
        this.formaPagoNombre = formaPagoNombre;
        this.actualizadoEn = Instant.now();
    }

    /** Lista para facturar: con credenciales verificadas y el tipo de factura, el vendedor y la forma de pago elegidos. */
    boolean lista() {
        return verificadaEn != null && comprobanteId != null && vendedorId != null && formaPagoId != null;
    }

    UUID getId() { return id; }
    UUID getTenantId() { return tenantId; }
    String getUsuario() { return usuario; }
    String getClaveCifrada() { return claveCifrada; }
    String getTokenCifrado() { return tokenCifrado; }
    Instant getTokenVence() { return tokenVence; }
    Long getComprobanteId() { return comprobanteId; }
    String getComprobanteNombre() { return comprobanteNombre; }
    Long getVendedorId() { return vendedorId; }
    String getVendedorNombre() { return vendedorNombre; }
    Long getFormaPagoId() { return formaPagoId; }
    String getFormaPagoNombre() { return formaPagoNombre; }
    Instant getVerificadaEn() { return verificadaEn; }
    String getUltimoError() { return ultimoError; }
    Instant getActualizadoEn() { return actualizadoEn; }
}
