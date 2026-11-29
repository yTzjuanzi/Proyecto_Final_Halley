-- Pruebas del esquema. Usar SOLO en una base de prueba recién creada.
-- psql -v ON_ERROR_STOP=1 -d halley_prueba -f db/001_c3.sql -f db/pruebas_c3.sql
BEGIN;
CREATE OR REPLACE FUNCTION pg_temp.comprobar(nombre text, ok boolean) RETURNS text
LANGUAGE plpgsql AS $$
BEGIN
    IF ok IS NOT TRUE THEN RAISE EXCEPTION 'FALLA: %', nombre; END IF;
    RETURN 'ok  ' || nombre;
END $$;

SELECT pg_temp.comprobar('lectura nueva', recibir_lectura('a-1', 'uno'::bytea) = 'guardada');
SELECT pg_temp.comprobar('reintento idéntico', recibir_lectura('a-1', 'uno'::bytea) = 'repetida');
SELECT pg_temp.comprobar('mismo id, otro contenido', recibir_lectura('a-1', 'otro'::bytea) = 'conflicto');
SELECT pg_temp.comprobar('el conflicto deja rastro', (SELECT count(*) = 1 FROM conflicto_envio));
SELECT pg_temp.comprobar('ilegible se guarda', recibir_lectura(NULL, '\xff00'::bytea) = 'guardada');
SELECT pg_temp.comprobar('segunda lectura', recibir_lectura('a-2', 'dos'::bytea) = 'guardada');
SELECT pg_temp.comprobar('tres pendientes',
  (SELECT count(*) = 3 FROM lectura_viva l LEFT JOIN resultado_vivo r USING (seq) WHERE r.seq IS NULL));

SELECT pg_temp.comprobar('evento usado',
  registrar_resultado((SELECT seq FROM lectura_viva WHERE id_mensaje='a-1'),
                      'usada', NULL, '[]', 'k1', '{}') = 'usada');
SELECT pg_temp.comprobar('procesar dos veces no duplica',
  registrar_resultado((SELECT seq FROM lectura_viva WHERE id_mensaje='a-1'),
                      'usada', NULL, '[]', 'k1', '{}') = 'usada');
SELECT pg_temp.comprobar('mismo hecho con otro id es duplicado',
  registrar_resultado((SELECT seq FROM lectura_viva WHERE id_mensaje='a-2'),
                      'usada', NULL, '[]', 'k1', '{}') = 'duplicada');
SELECT pg_temp.comprobar('el duplicado tiene motivo',
  (SELECT motivo LIKE 'mismo hecho%' FROM resultado_vivo WHERE estado='duplicada'));
SELECT pg_temp.comprobar('un solo evento', (SELECT count(*) = 1 FROM evento_vivo));

DO $$
DECLARE orden text;
BEGIN
    FOREACH orden IN ARRAY ARRAY[
        'UPDATE lectura_viva SET crudo = ''x''', 'DELETE FROM evento_vivo',
        'DELETE FROM resultado_vivo', 'TRUNCATE conflicto_envio'] LOOP
        BEGIN
            EXECUTE orden;
            RAISE EXCEPTION 'FALLA: se permitió %', orden;
        EXCEPTION WHEN raise_exception THEN
            IF SQLERRM LIKE 'FALLA%' THEN RAISE; END IF;
        END;
    END LOOP;
    RAISE NOTICE 'ok  update, delete y truncate bloqueados';
END $$;
ROLLBACK;
