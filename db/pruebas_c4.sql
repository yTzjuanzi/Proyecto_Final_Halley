-- Pruebas del esquema de C4. Usar SOLO en una base de prueba recién creada.
-- psql -v ON_ERROR_STOP=1 -d halley_prueba -f db/001_c3.sql -f db/002_c4.sql -f db/pruebas_c4.sql
-- Repite las mismas instrucciones que ejecuta RegistroPostgres.java.
BEGIN;
CREATE OR REPLACE FUNCTION pg_temp.comprobar(nombre text, ok boolean) RETURNS text
LANGUAGE plpgsql AS $$
BEGIN
    IF ok IS NOT TRUE THEN RAISE EXCEPTION 'FALLA: %', nombre; END IF;
    RETURN 'ok  ' || nombre;
END $$;

-- Ana pregunta con la evidencia de los archivos (versión 0) y pide aviso
INSERT INTO c4_investigador (nombre) VALUES ('ana') ON CONFLICT DO NOTHING;
INSERT INTO c4_respuesta (huella, clave, veredicto, respuesta)
VALUES ('h0', '{"tipo":"quien_pudo_estar","modulo":"ALM"}', 'no_se_puede_saber', '{"veredicto":"no_se_puede_saber"}')
ON CONFLICT DO NOTHING;
INSERT INTO c4_consulta (id, investigador, pregunta, version_evidencia, huella, clave, recibida_en)
VALUES ('c1', 'ana', '{"tipo":"quien_pudo_estar","modulo":"ALM"}', 0, 'h0',
        '{"tipo":"quien_pudo_estar","modulo":"ALM"}', now())
ON CONFLICT (id) DO NOTHING;
INSERT INTO c4_suscripcion (id, consulta_id) VALUES ('s1', 'c1') ON CONFLICT DO NOTHING;

-- Beto hace la misma pregunta con la misma evidencia: comparte la respuesta
INSERT INTO c4_investigador (nombre) VALUES ('beto') ON CONFLICT DO NOTHING;
INSERT INTO c4_respuesta (huella, clave, veredicto, respuesta)
VALUES ('h0', '{"tipo":"quien_pudo_estar","modulo":"ALM"}', 'no_se_puede_saber', '{"veredicto":"no_se_puede_saber"}')
ON CONFLICT DO NOTHING;
INSERT INTO c4_consulta (id, investigador, pregunta, version_evidencia, huella, clave, recibida_en)
VALUES ('c2', 'beto', '{"modulo":"ALM","tipo":"quien_pudo_estar"}', 0, 'h0',
        '{"tipo":"quien_pudo_estar","modulo":"ALM"}', now());

SELECT pg_temp.comprobar('una sola respuesta para la misma pregunta y evidencia',
  (SELECT count(*) = 1 FROM c4_respuesta));
SELECT pg_temp.comprobar('dos consultas la usan',
  (SELECT count(*) = 2 FROM c4_consulta WHERE huella = 'h0'));
SELECT pg_temp.comprobar('la suscripción está activa con la versión 0',
  (SELECT version = 0 AND investigador = 'ana' FROM c4_suscripcion_activa WHERE id = 's1'));

-- Llega evidencia (versión 5) y cambia la respuesta: alerta para Ana
INSERT INTO c4_respuesta (huella, clave, veredicto, respuesta)
VALUES ('h5', '{"tipo":"quien_pudo_estar","modulo":"ALM"}', 'si', '{"veredicto":"si"}') ON CONFLICT DO NOTHING;
INSERT INTO c4_alerta (id, suscripcion_id, version_anterior, version_nueva, huella, clave, mensaje, creada_en)
VALUES ('a1', 's1', 0, 5, 'h5', '{"tipo":"quien_pudo_estar","modulo":"ALM"}', '{"tipo":"alerta"}', now());

SELECT pg_temp.comprobar('la suscripción ahora conoce la versión 5 y su respuesta',
  (SELECT version = 5 AND respuesta = '{"veredicto":"si"}' FROM c4_suscripcion_activa WHERE id = 's1'));
SELECT pg_temp.comprobar('la alerta está pendiente y es solo de Ana',
  (SELECT count(*) = 1 AND bool_and(investigador = 'ana') FROM c4_alerta_pendiente));

-- Se entrega; reintentar la entrega no duplica
INSERT INTO c4_entrega (alerta_id) VALUES ('a1') ON CONFLICT DO NOTHING;
INSERT INTO c4_entrega (alerta_id) VALUES ('a1') ON CONFLICT DO NOTHING;
SELECT pg_temp.comprobar('ya no está pendiente', (SELECT count(*) = 0 FROM c4_alerta_pendiente));

-- Una alerta no puede ir hacia atrás en versiones
SELECT pg_temp.comprobar('versión nueva debe ser mayor', NOT EXISTS (SELECT 1 FROM c4_alerta WHERE version_nueva <= version_anterior));

-- Cancelar no borra: deja de estar activa
INSERT INTO c4_cancelacion (suscripcion_id) VALUES ('s1') ON CONFLICT DO NOTHING;
SELECT pg_temp.comprobar('cancelada', (SELECT count(*) = 0 FROM c4_suscripcion_activa));
SELECT pg_temp.comprobar('la suscripción sigue guardada', (SELECT count(*) = 1 FROM c4_suscripcion));

-- Reconstruir: qué respondió C4 a la consulta c2 y con qué evidencia
SELECT pg_temp.comprobar('respuesta pasada reconstruible',
  (SELECT r.respuesta = '{"veredicto":"no_se_puede_saber"}' AND c.version_evidencia = 0
     FROM c4_consulta c JOIN c4_respuesta r USING (huella, clave) WHERE c.id = 'c2'));

-- Solo inserción
DO $$
BEGIN
    BEGIN
        UPDATE c4_respuesta SET veredicto = 'si';
        RAISE EXCEPTION 'FALLA: se pudo modificar una respuesta';
    EXCEPTION WHEN raise_exception THEN
        IF SQLERRM LIKE 'FALLA%' THEN RAISE; END IF;
    END;
    BEGIN
        DELETE FROM c4_consulta;
        RAISE EXCEPTION 'FALLA: se pudo borrar una consulta';
    EXCEPTION WHEN raise_exception THEN
        IF SQLERRM LIKE 'FALLA%' THEN RAISE; END IF;
    END;
END $$;
SELECT 'ok  las tablas de C4 no se pueden modificar ni borrar';

ROLLBACK;   -- la base de prueba queda como estaba
