-- Fase 3 de RIPS, entrega 2: conexión con la API del Ministerio (FEV-RIPS, LoginSISPRO). La clave de SISPRO no se
-- guarda: se pide al iniciar sesión y solo queda el token, cifrado, mientras sirve (docs/diseno-rips.md, Fase 3).
CREATE TABLE sispro_conexiones (
    id               BINARY(16)   NOT NULL PRIMARY KEY,
    tenant_id        BINARY(16)   NOT NULL,
    tipo_documento   VARCHAR(3)   NOT NULL,  -- de la persona con usuario de SISPRO (representante o delegado)
    numero_documento VARCHAR(20)  NOT NULL,
    token_cifrado    TEXT         NULL,
    token_vence      DATETIME(6)  NULL,
    verificada_en    DATETIME(6)  NULL,      -- último inicio de sesión correcto
    verificada_por   BINARY(16)   NULL,
    ultimo_error     VARCHAR(500) NULL,
    actualizado_en   DATETIME(6)  NOT NULL,
    CONSTRAINT fk_sispro_conexiones_consultorio FOREIGN KEY (tenant_id) REFERENCES consultorios (id),
    CONSTRAINT uq_sispro_conexiones_tenant UNIQUE (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
