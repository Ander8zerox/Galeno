-- Factura electrónica emitida en Siigo desde Galenum (docs/diseno-rips.md, Fase 4, entrega 2).

-- Siigo exige un grupo de inventario para crear los servicios (los CUPS) que se facturan.
ALTER TABLE siigo_conexiones
    ADD COLUMN grupo_inventario_id     BIGINT       NULL AFTER forma_pago_nombre,
    ADD COLUMN grupo_inventario_nombre VARCHAR(160) NULL AFTER grupo_inventario_id;

CREATE TABLE facturas_electronicas (
    id                BINARY(16)     NOT NULL PRIMARY KEY,
    tenant_id         BINARY(16)     NOT NULL,
    atencion_id       BINARY(16)     NOT NULL,
    paciente_id       BINARY(16)     NOT NULL,
    -- ENVIANDO (en cola), EN_DIAN (creada en Siigo, sin respuesta de la DIAN), ACEPTADA, RECHAZADA, ERROR
    estado            VARCHAR(10)    NOT NULL,
    total             DECIMAL(14, 2) NOT NULL,
    cliente           TEXT           NOT NULL, -- JSON: documento, nombres, dirección, municipio, correo, teléfono
    detalle           TEXT           NOT NULL, -- JSON: los ítems enviados (CUPS, descripción, cantidad, valor)
    enviar_correo     BOOLEAN        NOT NULL,
    intento           INT            NOT NULL, -- va en la Idempotency-Key: uno nuevo solo al reintentar un ERROR
    llamadas          INT            NOT NULL, -- llamadas a Siigo del intento actual (para el reintento con espera)
    proxima_accion    DATETIME(6)    NULL,     -- cuándo el trabajo en segundo plano la vuelve a mirar
    siigo_id          VARCHAR(40)    NULL,
    numero            VARCHAR(40)    NULL,     -- p. ej. FES-125
    cufe              VARCHAR(120)   NULL,
    error             VARCHAR(1000)  NULL,
    enviada_en        DATETIME(6)    NULL,     -- cuando Siigo la creó
    aceptada_en       DATETIME(6)    NULL,
    creada_por        BINARY(16)     NOT NULL,
    creada_en         DATETIME(6)    NOT NULL,
    actualizada_en    DATETIME(6)    NOT NULL,
    CONSTRAINT fk_facturas_electronicas_consultorio FOREIGN KEY (tenant_id) REFERENCES consultorios (id),
    CONSTRAINT fk_facturas_electronicas_paciente FOREIGN KEY (paciente_id) REFERENCES pacientes (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX ix_facturas_electronicas_atencion ON facturas_electronicas (tenant_id, atencion_id);
CREATE INDEX ix_facturas_electronicas_pendientes ON facturas_electronicas (estado, proxima_accion);
