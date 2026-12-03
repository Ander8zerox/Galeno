-- La clave de SISPRO, solo si el consultorio autoriza recordarla (casilla "Recordar la clave"): cifrada, para renovar
-- la sesión cuando el Ministerio la cierra. Queda quién lo autorizó y cuándo.
ALTER TABLE sispro_conexiones
    ADD COLUMN clave_cifrada       VARCHAR(600) NULL AFTER numero_documento,
    ADD COLUMN clave_autorizada_en DATETIME(6)  NULL AFTER clave_cifrada,
    ADD COLUMN clave_autorizada_por BINARY(16)  NULL AFTER clave_autorizada_en;
