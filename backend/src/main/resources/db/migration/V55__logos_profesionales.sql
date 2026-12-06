-- Logo del profesional en el encabezado de los documentos que genera (atención, fórmula, formatos, presupuesto).
-- Uno por profesional en cada consultorio. PNG o JPG pequeño (lo valida LogoProfesionalService).
CREATE TABLE logos_profesionales (
    id             BINARY(16)  NOT NULL PRIMARY KEY,
    tenant_id      BINARY(16)  NOT NULL,
    usuario_id     BINARY(16)  NOT NULL,
    imagen         MEDIUMBLOB  NOT NULL,
    tipo           VARCHAR(20) NOT NULL,
    actualizado_en DATETIME(6) NOT NULL,
    CONSTRAINT uk_logos_profesionales UNIQUE (tenant_id, usuario_id),
    CONSTRAINT fk_logos_profesionales_consultorio FOREIGN KEY (tenant_id) REFERENCES consultorios (id),
    CONSTRAINT fk_logos_profesionales_usuario FOREIGN KEY (usuario_id) REFERENCES usuarios (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
