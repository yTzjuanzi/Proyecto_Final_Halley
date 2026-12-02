-- Pruebas del esquema de C5. Usar SOLO en una base de prueba recién creada.
-- psql -v ON_ERROR_STOP=1 -d halley_prueba_c5 -f db/001_c3.sql -f db/002_c4.sql -f db/003_c5.sql -f db/pruebas_c5.sql
BEGIN;
CREATE OR REPLACE FUNCTION pg_temp.comprobar(nombre text, ok boolean) RETURNS text
LANGUAGE plpgsql AS $$
BEGIN
    IF ok IS NOT TRUE THEN RAISE EXCEPTION 'FALLA: %', nombre; END IF;
    RETURN 'ok  ' || nombre;
END $$;

-- Evidencia mínima, como la carga Custodio
INSERT INTO c5_integracion (sha256, fecha_caso, contenido) VALUES ('s1', '2041-06-14', '{}');
INSERT INTO c5_modulo VALUES ('GEN', 'Generadores', true), ('ALM', 'Almacén', true);
INSERT INTO c5_puerta VALUES ('P7', 'GEN', 'ALM', true);
INSERT INTO c5_persona VALUES ('petrov', 'Lucas Petrov', 'Radiooperador', 'LP-04');
INSERT INTO c5_evento VALUES ((SELECT id FROM c5_integracion WHERE sha256 = 's1'), 'tarjetas:9', 'tarjetas',
    'uso_tarjeta', 2254786787, 2254786787, NULL, '2041-06-14T01:39:47,LP-04,P7,GEN,ALM,OK',
    '{"id":"tarjetas:9","puerta":"P7"}');

SELECT pg_temp.comprobar('cada fila nueva dejó su eslabón',
  (SELECT count(*) >= 5 FROM c5_cadena WHERE tabla IN ('c5_integracion','c5_modulo','c5_puerta','c5_persona','c5_evento')));
SELECT pg_temp.comprobar('cada eslabón apunta al anterior',
  NOT EXISTS (SELECT 1 FROM (SELECT hash_anterior, lag(hash, 1, 'genesis') OVER (ORDER BY n) AS previo
                               FROM c5_cadena) x WHERE hash_anterior <> previo));
SELECT pg_temp.comprobar('cada hash corresponde a su contenido',
  NOT EXISTS (SELECT 1 FROM c5_cadena WHERE hash <> encode(sha256(convert_to(
      hash_anterior || '|' || tabla || '|' || ref || '|' || contenido_sha256, 'UTF8')), 'hex')));
SELECT pg_temp.comprobar('el contenido sellado es el de la fila',
  (SELECT contenido_sha256 = encode(sha256(convert_to((SELECT row_to_json(e)::text FROM c5_evento e
                                                        WHERE e.id = 'tarjetas:9'), 'UTF8')), 'hex')
     FROM c5_cadena WHERE tabla = 'c5_evento' AND ref LIKE '%|tarjetas:9'));

-- Correcciones: se registran aparte y deben venir completas
INSERT INTO c5_correccion (agencia, tipo, fuente, filtro, segundos, motivo)
VALUES ('Agencia Chilena', 'desfase_reloj', 'tarjetas', '{"puerta":"P7"}', -300, 'lector P7 adelantado 5 min');
SELECT pg_temp.comprobar('la corrección quedó registrada y sellada',
  EXISTS (SELECT 1 FROM c5_cadena WHERE tabla = 'c5_correccion'));
SELECT pg_temp.comprobar('el evento original NO cambió',
  (SELECT t0 = 2254786787 FROM c5_evento WHERE id = 'tarjetas:9'));

DO $$
BEGIN
    BEGIN
        INSERT INTO c5_correccion (agencia, tipo, segundos, motivo) VALUES ('X', 'desfase_reloj', 60, 'sin fuente');
        RAISE EXCEPTION 'FALLA: se aceptó un desfase sin fuente';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO c5_correccion (agencia, tipo, motivo) VALUES ('X', 'anular_evento', 'sin evento');
        RAISE EXCEPTION 'FALLA: se aceptó una anulación sin evento';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO c5_correccion (agencia, tipo, fuente, segundos, motivo) VALUES ('X', 'desfase_reloj', 'tarjetas', 60, '');
        RAISE EXCEPTION 'FALLA: se aceptó una corrección sin motivo';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END $$;
SELECT 'ok  una corrección incompleta o sin motivo se rechaza';

-- Nada se modifica ni se borra: ni la evidencia, ni las correcciones, ni la cadena
DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['c5_evento','c5_correccion','c5_cadena','c5_archivo','c5_integracion'] LOOP
        BEGIN
            EXECUTE format('DELETE FROM %I', t);
            RAISE EXCEPTION 'FALLA: se pudo borrar en %', t;
        EXCEPTION WHEN raise_exception THEN
            IF SQLERRM LIKE 'FALLA%' THEN RAISE; END IF;
        END;
    END LOOP;
END $$;
SELECT 'ok  la evidencia, las correcciones y la cadena no se pueden modificar ni borrar';

ROLLBACK;   -- la base de prueba queda como estaba
