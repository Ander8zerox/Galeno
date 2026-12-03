-- Fase 3 de RIPS, entrega 3: cada envío de un lote al MUV del Ministerio (CargarFevRips o CargarRipsSinFactura), en
-- segundo plano como la factura electrónica. El resultado (CUV o rechazos) se copia al lote; aquí queda el historial.
CREATE TABLE rips_envios_muv (
    id               BINARY(16)   NOT NULL PRIMARY KEY,
    tenant_id        BINARY(16)   NOT NULL,
    lote_id          BINARY(16)   NOT NULL,
    intento          INT          NOT NULL,
    estado           VARCHAR(12)  NOT NULL,  -- ENVIANDO, VALIDADO, RECHAZADO, ERROR
    proxima_accion   DATETIME(6)  NULL,      -- cuándo lo toma el envío en segundo plano (solo ENVIANDO)
    llamadas         INT          NOT NULL DEFAULT 0,
    proceso_id       BIGINT       NULL,
    cuv              CHAR(96)     NULL,
    fecha_radicacion VARCHAR(40)  NULL,
    reglas           MEDIUMTEXT   NULL,
    error            VARCHAR(500) NULL,
    enviado_por      BINARY(16)   NOT NULL,
    creado_en        DATETIME(6)  NOT NULL,
    terminado_en     DATETIME(6)  NULL,
    CONSTRAINT fk_rips_envios_muv_consultorio FOREIGN KEY (tenant_id) REFERENCES consultorios (id),
    CONSTRAINT fk_rips_envios_muv_lote FOREIGN KEY (lote_id) REFERENCES rips_lotes (id) ON DELETE CASCADE,
    CONSTRAINT uq_rips_envios_muv_intento UNIQUE (lote_id, intento),
    INDEX ix_rips_envios_muv_pendientes (estado, proxima_accion)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
