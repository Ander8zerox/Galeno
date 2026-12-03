package com.galeno.rips;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.TenantId;

/** El XML de la factura del lote tal como se cargó (AttachedDocument de la DIAN o la factura): el MUV lo pide completo. */
@Entity
@Table(name = "rips_lote_xml")
class LoteXml {

    @Id
    @Column(name = "lote_id")
    private UUID loteId;

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(length = 200)
    private String nombre;

    @Column(nullable = false, columnDefinition = "MEDIUMBLOB")
    private byte[] contenido;

    protected LoteXml() {
    }

    LoteXml(UUID loteId, String nombre, byte[] contenido) {
        this.loteId = loteId;
        this.nombre = nombre;
        this.contenido = contenido;
    }

    void reemplazar(String nombre, byte[] contenido) {
        this.nombre = nombre;
        this.contenido = contenido;
    }

    String getNombre() {
        return nombre;
    }

    byte[] getContenido() {
        return contenido;
    }
}
