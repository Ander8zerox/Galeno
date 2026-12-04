-- Preferencia del profesional: plegar en la atención los signos vitales, la revisión por sistemas y el examen físico
-- (p. ej. en odontología). NULL: se decide por la especialidad.
ALTER TABLE perfiles_medicos ADD COLUMN plegar_generales BOOLEAN NULL;
