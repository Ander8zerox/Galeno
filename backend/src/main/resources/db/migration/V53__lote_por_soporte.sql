-- Lotes que subió soporte de Galenum desde la consola de la plataforma, a nombre del consultorio
-- (el consultorio los revisa y confirma).
ALTER TABLE lotes_importacion ADD COLUMN por_soporte BOOLEAN NOT NULL DEFAULT FALSE;
