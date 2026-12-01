-- Dirección del domicilio del paciente (Res. 1995 de 1999, datos de identificación). La toma la factura electrónica.
ALTER TABLE pacientes ADD COLUMN direccion VARCHAR(256) NULL AFTER email;
