package com.galeno.identidad;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.TenantId;
import org.hibernate.annotations.UuidGenerator;

/** Logo del profesional en este consultorio: va en el encabezado de los documentos que él genera. */
@Entity
@Table(name = "logos_profesionales")
class LogoProfesional {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "usuario_id", nullable = false, updatable = false)
    private UUID usuarioId;

    @Column(nullable = false, columnDefinition = "MEDIUMBLOB")
    private byte[] imagen;

    @Column(nullable = false, length = 20)
    private String tipo;

    @Column(name = "actualizado_en", nullable = false)
    private Instant actualizadoEn;

    protected LogoProfesional() {
    }

    LogoProfesional(UUID usuarioId) {
        this.usuarioId = usuarioId;
    }

    void reemplazar(byte[] imagen, String tipo) {
        this.imagen = imagen;
        this.tipo = tipo;
        this.actualizadoEn = Instant.now();
    }

    byte[] getImagen() {
        return imagen;
    }

    String getTipo() {
        return tipo;
    }
}
