-- Pruebas del esquema de C6. Usar SOLO en una base de prueba (por ejemplo halley_prueba_c5).
-- psql -v ON_ERROR_STOP=1 -d halley_prueba_c5 -f db/004_c6.sql -f db/pruebas_c6.sql
BEGIN;
CREATE OR REPLACE FUNCTION pg_temp.comprobar(nombre text, ok boolean) RETURNS text
LANGUAGE plpgsql AS $$
BEGIN
    IF ok IS NOT TRUE THEN RAISE EXCEPTION 'FALLA: %', nombre; END IF;
    RETURN 'ok  ' || nombre;
END $$;

SELECT pg_temp.comprobar('el expediente trae todas las secciones del informe',
  (SELECT count(*) = 13 FROM json_object_keys(c6_expediente())));
SELECT pg_temp.comprobar('línea de tiempo, problemas y consultas son listas',
  (SELECT json_typeof(e->'eventos') = 'array' AND json_typeof(e->'problemas') = 'array'
          AND json_typeof(e->'consultas') = 'array' FROM (SELECT c6_expediente() AS e) x));

SELECT c6_registrar('prueba', 0, 0, 0, '<html>Informe de prueba: Valcárcel</html>');
SELECT pg_temp.comprobar('la base calculó el SHA-256 del informe',
  (SELECT sha256 = encode(sha256(convert_to(contenido, 'UTF8')), 'hex') FROM c6_informe
    WHERE solicitado_por = 'prueba'));
SELECT pg_temp.comprobar('el informe entró a la cadena de custodia',
  EXISTS (SELECT 1 FROM c5_cadena WHERE tabla = 'c6_informe'));

DO $$
BEGIN
    BEGIN
        UPDATE c6_informe SET contenido = 'otro';
        RAISE EXCEPTION 'FALLA: se pudo cambiar un informe';
    EXCEPTION WHEN raise_exception THEN
        IF SQLERRM LIKE 'FALLA%' THEN RAISE; END IF;
    END;
END $$;
SELECT 'ok  un informe guardado no se puede cambiar';

ROLLBACK;
