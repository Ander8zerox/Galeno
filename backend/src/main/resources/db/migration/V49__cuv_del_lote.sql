-- Fase 3 de RIPS, entrega 1: el resultado del validador del Ministerio (MUV) que el consultorio registra en el lote
-- (el CUV si lo validó, o las reglas que no pasó) y el XML original de la factura, que el MUV pide completo.
ALTER TABLE rips_lotes
    ADD COLUMN muv_estado         VARCHAR(20) NULL AFTER json,      -- VALIDADO o RECHAZADO
    ADD COLUMN cuv                CHAR(96)    NULL AFTER muv_estado,
    ADD COLUMN muv_fecha          VARCHAR(40) NULL AFTER cuv,       -- la fecha de radicación, como la escribe el MUV
    ADD COLUMN muv_reglas         MEDIUMTEXT  NULL AFTER muv_fecha, -- JSON: las reglas de rechazo o de notificación
    ADD COLUMN muv_registrado_por BINARY(16)  NULL AFTER muv_reglas,
    ADD COLUMN muv_registrado_en  DATETIME(6) NULL AFTER muv_registrado_por;

-- Aparte del lote, para no leer el archivo cada vez que se lista o se abre un lote.
CREATE TABLE rips_lote_xml
(
    lote_id   BINARY(16) NOT NULL PRIMARY KEY,
    tenant_id BINARY(16) NOT NULL,
    nombre    VARCHAR(200) NULL,
    contenido MEDIUMBLOB NOT NULL, -- hasta 5 MB (FacturaXml.MAX_BYTES)
    CONSTRAINT fk_rips_lote_xml_lote FOREIGN KEY (lote_id) REFERENCES rips_lotes (id) ON DELETE CASCADE
);
