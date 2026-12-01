-- Conexión de cada consultorio con su cuenta de Siigo Nube para la factura electrónica (docs/diseno-rips.md, Fase 4).
-- La clave de la API y el token van cifrados (shared.security.CifradoSecretos); nunca salen en respuestas ni en logs.

CREATE TABLE siigo_conexiones (
    id                 BINARY(16)   NOT NULL PRIMARY KEY,
    tenant_id          BINARY(16)   NOT NULL,
    usuario            VARCHAR(120) NOT NULL,  -- usuario de la API (Siigo Nube > Alianzas > Mi credencial API)
    clave_cifrada      VARCHAR(600) NOT NULL,
    token_cifrado      TEXT         NULL,      -- dura 24 h; se renueva al vencer o ante un 401
    token_vence        DATETIME(6)  NULL,
    comprobante_id     BIGINT       NULL,      -- tipo de factura de venta (el comprobante de salud)
    comprobante_nombre VARCHAR(160) NULL,
    vendedor_id        BIGINT       NULL,
    vendedor_nombre    VARCHAR(160) NULL,
    forma_pago_id      BIGINT       NULL,
    forma_pago_nombre  VARCHAR(160) NULL,
    verificada_en      DATETIME(6)  NULL,      -- última autenticación correcta
    ultimo_error       VARCHAR(500) NULL,
    actualizado_en     DATETIME(6)  NOT NULL,
    CONSTRAINT fk_siigo_conexiones_consultorio FOREIGN KEY (tenant_id) REFERENCES consultorios (id),
    CONSTRAINT uq_siigo_conexiones_consultorio UNIQUE (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
