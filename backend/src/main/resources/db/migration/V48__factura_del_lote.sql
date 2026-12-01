-- La factura electrónica también puede ser la de un lote de RIPS (a la EPS o al convenio): sin atención ni paciente.
ALTER TABLE facturas_electronicas
    MODIFY COLUMN atencion_id BINARY(16) NULL,
    MODIFY COLUMN paciente_id BINARY(16) NULL,
    ADD COLUMN lote_id BINARY(16) NULL AFTER paciente_id;

CREATE INDEX ix_facturas_electronicas_lote ON facturas_electronicas (tenant_id, lote_id);
