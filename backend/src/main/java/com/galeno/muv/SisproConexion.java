package com.galeno.muv;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.TenantId;
import org.hibernate.annotations.UuidGenerator;

/**
 * La conexión del consultorio con el Ministerio (SISPRO): quién inicia sesión y el último token, cifrado. La clave solo
 * se guarda (cifrada) si el consultorio autorizó recordarla, con quién y cuándo. Una por consultorio.
 */
@Entity
@Table(name = "sispro_conexiones")
class SisproConexion {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "tipo_documento", nullable = false, length = 3)
    private String tipoDocumento;

    @Column(name = "numero_documento", nullable = false, length = 20)
    private String numeroDocumento;

    @Column(name = "clave_cifrada", length = 600)
    private String claveCifrada;

    @Column(name = "clave_autorizada_en")
    private Instant claveAutorizadaEn;

    @Column(name = "clave_autorizada_por")
    private UUID claveAutorizadaPor;

    @Column(name = "token_cifrado", columnDefinition = "TEXT")
    private String tokenCifrado;

    @Column(name = "token_vence")
    private Instant tokenVence;

    @Column(name = "verificada_en")
    private Instant verificadaEn;

    @Column(name = "verificada_por")
    private UUID verificadaPor;

    @Column(name = "ultimo_error", length = 500)
    private String ultimoError;

    @Column(name = "actualizado_en", nullable = false)
    private Instant actualizadoEn;

    protected SisproConexion() {
    }

    SisproConexion(String tipoDocumento, String numeroDocumento) {
        persona(tipoDocumento, numeroDocumento);
    }

    /** Otra persona: la sesión anterior ya no es suya. */
    void persona(String tipoDocumento, String numeroDocumento) {
        if (!tipoDocumento.equals(this.tipoDocumento) || !numeroDocumento.equals(this.numeroDocumento)) {
            this.tokenCifrado = null;
            this.tokenVence = null;
            this.verificadaEn = null;
            this.verificadaPor = null;
            olvidarClave();
        }
        this.tipoDocumento = tipoDocumento;
        this.numeroDocumento = numeroDocumento;
        this.actualizadoEn = Instant.now();
    }

    void sesion(String tokenCifrado, Instant vence, UUID usuarioId) {
        this.tokenCifrado = tokenCifrado;
        this.tokenVence = vence;
        this.verificadaEn = Instant.now();
        this.verificadaPor = usuarioId;
        this.ultimoError = null;
    }

    /** Con la autorización de quien la escribió (casilla "Recordar la clave"). */
    void recordarClave(String claveCifrada, UUID usuarioId) {
        if (this.claveCifrada == null) {
            this.claveAutorizadaEn = Instant.now();
            this.claveAutorizadaPor = usuarioId;
        }
        this.claveCifrada = claveCifrada;
    }

    void olvidarClave() {
        this.claveCifrada = null;
        this.claveAutorizadaEn = null;
        this.claveAutorizadaPor = null;
    }

    boolean claveRecordada() {
        return claveCifrada != null;
    }

    void cerrarSesion() {
        this.tokenCifrado = null;
        this.tokenVence = null;
    }

    void error(String mensaje) {
        this.ultimoError = mensaje == null ? null : mensaje.substring(0, Math.min(500, mensaje.length()));
    }

    /** Con un token que aún sirve. */
    boolean conSesion(Instant ahora) {
        return tokenCifrado != null && tokenVence != null && tokenVence.isAfter(ahora);
    }

    UUID getTenantId() { return tenantId; }
    String getTipoDocumento() { return tipoDocumento; }
    String getNumeroDocumento() { return numeroDocumento; }
    String getClaveCifrada() { return claveCifrada; }
    Instant getClaveAutorizadaEn() { return claveAutorizadaEn; }
    UUID getClaveAutorizadaPor() { return claveAutorizadaPor; }
    String getTokenCifrado() { return tokenCifrado; }
    Instant getTokenVence() { return tokenVence; }
    Instant getVerificadaEn() { return verificadaEn; }
    UUID getVerificadaPor() { return verificadaPor; }
    String getUltimoError() { return ultimoError; }
}
