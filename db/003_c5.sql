-- C5: custodiar la evidencia.
-- Requiere db/001_c3.sql y db/002_c4.sql. Se puede ejecutar varias veces sin borrar datos.
--
-- Tres ideas:
--   1. MODELO: la evidencia original de C1 (archivos crudos, personas, módulos, puertas,
--      líneas leídas, eventos y problemas) también queda en la base, no solo en un archivo.
--   2. CADENA DE HUELLAS: cada fila que entra a una tabla de evidencia, consulta o
--      respuesta deja un eslabón en c5_cadena con el SHA-256 de su contenido y el del
--      eslabón anterior. Cambiar o borrar cualquier fila rompe la cadena desde ahí.
--   3. CORRECCIONES APARTE: una corrección de una agencia es una fila nueva en
--      c5_correccion. La evidencia original nunca se toca.
BEGIN;
-- Mismo formato de texto que usan los triggers (para sellar lo que ya existía).
SET LOCAL timezone = 'UTC';
SET LOCAL bytea_output = 'hex';

-- ===================================================================== modelo

-- Las ocho fuentes del enunciado: seis de evidencia y dos de referencia.
CREATE TABLE IF NOT EXISTS c5_fuente (
    id       text PRIMARY KEY,
    archivo  text NOT NULL UNIQUE,
    tipo     text NOT NULL CHECK (tipo IN ('evidencia', 'referencia'))
);
INSERT INTO c5_fuente (id, archivo, tipo) VALUES
    ('tarjetas',    'tarjetas.csv',    'evidencia'),
    ('radio',       'radio.txt',       'evidencia'),
    ('energia',     'energia.json',    'evidencia'),
    ('presencia',   'presencia.csv',   'evidencia'),
    ('temperatura', 'temperatura.csv', 'evidencia'),
    ('bitacora',    'bitacora.txt',    'evidencia'),
    ('personal',    'personal.csv',    'referencia'),
    ('estacion',    'estacion.csv',    'referencia')
ON CONFLICT DO NOTHING;

-- Cada archivo tal como se recuperó, byte por byte.
CREATE TABLE IF NOT EXISTS c5_archivo (
    id          bigserial   PRIMARY KEY,
    fuente      text        NOT NULL REFERENCES c5_fuente (id),
    sha256      text        NOT NULL,
    bytes       bigint      NOT NULL,
    contenido   bytea       NOT NULL,
    cargado_en  timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (fuente, sha256)
);

-- Lo que produjo C1 (salida/evidencia.json), texto exacto. C4 arma sus instantáneas
-- desde aquí: por eso cualquier respuesta se puede reconstruir solo con la base.
CREATE TABLE IF NOT EXISTS c5_integracion (
    id          bigserial   PRIMARY KEY,
    sha256      text        NOT NULL UNIQUE,
    fecha_caso  date        NOT NULL,
    contenido   text        NOT NULL,
    cargada_en  timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE IF NOT EXISTS c5_modulo (
    id                text    PRIMARY KEY,
    nombre            text    NOT NULL,
    sensor_presencia  boolean NOT NULL
);

CREATE TABLE IF NOT EXISTS c5_puerta (
    id        text    PRIMARY KEY,
    modulo_a  text    NOT NULL REFERENCES c5_modulo (id),
    modulo_b  text    NOT NULL REFERENCES c5_modulo (id),
    lector    boolean NOT NULL
);

CREATE TABLE IF NOT EXISTS c5_persona (
    id       text PRIMARY KEY,               -- identidad única (C1): valcarcel, petrov...
    nombre   text NOT NULL,
    cargo    text NOT NULL,
    tarjeta  text NOT NULL UNIQUE
);

CREATE TABLE IF NOT EXISTS c5_acceso (
    persona  text NOT NULL REFERENCES c5_persona (id),
    puerta   text NOT NULL REFERENCES c5_puerta (id),
    PRIMARY KEY (persona, puerta)
);

-- Cómo se nombra a cada persona en los textos (jefe, Luka, Doc...).
CREATE TABLE IF NOT EXISTS c5_alias (
    persona    text NOT NULL REFERENCES c5_persona (id),
    texto      text NOT NULL,
    confianza  text NOT NULL,
    motivo     text NOT NULL,
    PRIMARY KEY (persona, texto)
);

-- Cada línea original leída por C1 y qué se hizo con ella (usado, descartado...).
-- Ningún dato se descarta sin rastro: aquí queda el motivo.
CREATE TABLE IF NOT EXISTS c5_registro (
    integracion  bigint NOT NULL REFERENCES c5_integracion (id),
    origen       text   NOT NULL,            -- tarjetas:5
    fuente       text   NOT NULL REFERENCES c5_fuente (id),
    linea        int    NOT NULL,
    texto        text   NOT NULL,
    estado       text   NOT NULL,
    motivos      jsonb  NOT NULL,
    PRIMARY KEY (integracion, origen)
);

-- La línea de tiempo integrada por C1 (los eventos en vivo están en evento_vivo, de C3).
CREATE TABLE IF NOT EXISTS c5_evento (
    integracion  bigint NOT NULL REFERENCES c5_integracion (id),
    id           text   NOT NULL,            -- tarjetas:9
    fuente       text   NOT NULL REFERENCES c5_fuente (id),
    tipo         text   NOT NULL,
    t0           bigint NOT NULL,
    t1           bigint NOT NULL,
    persona      text   REFERENCES c5_persona (id),   -- titular, hablante o autor, si se sabe
    original     text   NOT NULL,
    datos        jsonb  NOT NULL,            -- el evento completo, tal como lo escribió C1
    PRIMARY KEY (integracion, id),
    CHECK (t0 <= t1)
);

CREATE TABLE IF NOT EXISTS c5_problema (
    integracion  bigint NOT NULL REFERENCES c5_integracion (id),
    id           text   NOT NULL,            -- PRB-003
    tipo         text   NOT NULL,
    severidad    text   NOT NULL,
    descripcion  text   NOT NULL,
    eventos      jsonb  NOT NULL,
    origenes     jsonb  NOT NULL,
    PRIMARY KEY (integracion, id)
);

-- Correcciones enviadas por las agencias. Nunca cambian la evidencia: se aplican
-- encima, al armar la evidencia "corregida".
--   desfase_reloj: mueve la hora de los eventos de una fuente (opcionalmente solo los
--                  que coinciden con "filtro", por ejemplo {"puerta":"P4"}, o un evento).
--   anular_evento: la agencia declara que un evento no es válido.
CREATE TABLE IF NOT EXISTS c5_correccion (
    id             bigserial   PRIMARY KEY,
    agencia        text        NOT NULL CHECK (agencia <> ''),
    tipo           text        NOT NULL CHECK (tipo IN ('desfase_reloj', 'anular_evento')),
    fuente         text        REFERENCES c5_fuente (id),
    filtro         jsonb       NOT NULL DEFAULT '{}',
    evento         text,
    segundos       int,
    motivo         text        NOT NULL CHECK (motivo <> ''),
    registrada_en  timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK (tipo <> 'desfase_reloj' OR (fuente IS NOT NULL AND segundos IS NOT NULL AND segundos <> 0)),
    CHECK (tipo <> 'anular_evento' OR evento IS NOT NULL)
);

-- C4 guarda con qué evidencia respondió: original o corregida, y hasta qué corrección.
ALTER TABLE c4_consulta ADD COLUMN IF NOT EXISTS modo text NOT NULL DEFAULT 'original'
    CHECK (modo IN ('original', 'corregida'));
ALTER TABLE c4_consulta ADD COLUMN IF NOT EXISTS correcciones_hasta bigint NOT NULL DEFAULT 0
    CHECK (correcciones_hasta >= 0);

-- Toda la evidencia en una sola vista: la de los archivos (C1) y la que llegó en vivo (C3).
CREATE OR REPLACE VIEW c5_evidencia AS
SELECT e.id, 'archivo'::text AS canal, e.fuente, e.tipo, e.t0, e.t1, e.persona, e.original,
       NULL::bigint AS version_vivo, e.integracion
  FROM c5_evento e
UNION ALL
SELECT v.datos->>'id', 'vivo', v.datos->>'fuente', v.datos->>'tipo',
       (v.datos->>'t0')::bigint, (v.datos->>'t1')::bigint, v.datos->>'titular', v.datos->>'original',
       r.version, NULL
  FROM evento_vivo v JOIN resultado_vivo r ON r.seq = v.seq;

-- ========================================================= cadena de huellas

-- Qué tablas se custodian y cuál es su llave. Java lee esta misma lista para verificar.
CREATE TABLE IF NOT EXISTS c5_custodiada (
    tabla   text   PRIMARY KEY,
    claves  text[] NOT NULL,
    orden   int    NOT NULL UNIQUE
);
INSERT INTO c5_custodiada (tabla, claves, orden) VALUES
    ('c5_fuente',       '{id}',                  1),
    ('c5_archivo',      '{id}',                  2),
    ('c5_integracion',  '{id}',                  3),
    ('c5_modulo',       '{id}',                  4),
    ('c5_puerta',       '{id}',                  5),
    ('c5_persona',      '{id}',                  6),
    ('c5_acceso',       '{persona,puerta}',      7),
    ('c5_alias',        '{persona,texto}',       8),
    ('c5_registro',     '{integracion,origen}',  9),
    ('c5_evento',       '{integracion,id}',     10),
    ('c5_problema',     '{integracion,id}',     11),
    ('lectura_viva',    '{seq}',                12),
    ('conflicto_envio', '{id}',                 13),
    ('evento_vivo',     '{seq}',                14),
    ('resultado_vivo',  '{version}',            15),
    ('c5_correccion',   '{id}',                 16),
    ('c4_investigador', '{nombre}',             17),
    ('c4_respuesta',    '{huella,clave}',       18),
    ('c4_consulta',     '{id}',                 19),
    ('c4_suscripcion',  '{id}',                 20),
    ('c4_cancelacion',  '{suscripcion_id}',     21),
    ('c4_alerta',       '{id}',                 22),
    ('c4_entrega',      '{alerta_id}',          23)
ON CONFLICT DO NOTHING;

-- Un eslabón por fila custodiada:
--   contenido_sha256 = SHA-256 de row_to_json(fila)
--   hash             = SHA-256(hash_anterior | tabla | ref | contenido_sha256)
CREATE TABLE IF NOT EXISTS c5_cadena (
    n                 bigserial   PRIMARY KEY,
    tabla             text        NOT NULL REFERENCES c5_custodiada (tabla),
    ref               text        NOT NULL,
    contenido_sha256  text        NOT NULL,
    hash_anterior     text        NOT NULL,
    hash              text        NOT NULL UNIQUE,
    registrado_en     timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (tabla, ref)
);

-- Sellos: el último hash de la cadena en un momento. Además de guardarse aquí, C5 los
-- escribe en un archivo fuera de la base (custodia/sellos.txt) que las agencias guardan.
CREATE TABLE IF NOT EXISTS c5_sello (
    n          bigint      PRIMARY KEY REFERENCES c5_cadena (n),
    hash       text        NOT NULL,
    sellado_en timestamptz NOT NULL DEFAULT clock_timestamp()
);

-- Agrega un eslabón. Un eslabón a la vez (candado), así el orden de la cadena es único.
-- timezone y bytea_output fijos: el mismo contenido siempre da el mismo texto.
CREATE OR REPLACE FUNCTION c5_agregar_eslabon(p_tabla text, p_ref text, p_contenido text)
RETURNS void LANGUAGE plpgsql
SET timezone = 'UTC' SET bytea_output = 'hex' AS $$
DECLARE
    v_anterior  text;
    v_contenido text := encode(sha256(convert_to(p_contenido, 'UTF8')), 'hex');
BEGIN
    PERFORM pg_advisory_xact_lock(7005);
    SELECT hash INTO v_anterior FROM c5_cadena ORDER BY n DESC LIMIT 1;
    v_anterior := coalesce(v_anterior, 'genesis');
    INSERT INTO c5_cadena (tabla, ref, contenido_sha256, hash_anterior, hash)
    VALUES (p_tabla, p_ref, v_contenido, v_anterior,
            encode(sha256(convert_to(v_anterior || '|' || p_tabla || '|' || p_ref || '|' || v_contenido, 'UTF8')), 'hex'))
    ON CONFLICT (tabla, ref) DO NOTHING;
END $$;

CREATE OR REPLACE FUNCTION c5_encadenar() RETURNS trigger
LANGUAGE plpgsql SET timezone = 'UTC' SET bytea_output = 'hex' AS $$
DECLARE
    v_ref text;
BEGIN
    SELECT string_agg(to_jsonb(NEW) ->> c, '|' ORDER BY o) INTO v_ref
      FROM unnest(TG_ARGV) WITH ORDINALITY AS u(c, o);
    PERFORM c5_agregar_eslabon(TG_TABLE_NAME, v_ref, row_to_json(NEW)::text);
    RETURN NULL;
END $$;

-- Triggers: solo inserción en las tablas nuevas, y un eslabón por cada fila nueva.
DO $$
DECLARE
    t record;
BEGIN
    FOR t IN SELECT tabla, claves FROM c5_custodiada ORDER BY orden LOOP
        IF t.tabla LIKE 'c5_%' THEN
            EXECUTE format('DROP TRIGGER IF EXISTS solo_insercion ON %I', t.tabla);
            EXECUTE format('CREATE TRIGGER solo_insercion BEFORE UPDATE OR DELETE OR TRUNCATE ON %I
                            FOR EACH STATEMENT EXECUTE FUNCTION prohibir_cambios()', t.tabla);
        END IF;
        EXECUTE format('DROP TRIGGER IF EXISTS c5_cadena ON %I', t.tabla);
        EXECUTE format('CREATE TRIGGER c5_cadena AFTER INSERT ON %I FOR EACH ROW
                        EXECUTE FUNCTION c5_encadenar(%s)', t.tabla,
                       (SELECT string_agg(quote_literal(c), ', ') FROM unnest(t.claves) c));
    END LOOP;
END $$;

DROP TRIGGER IF EXISTS solo_insercion ON c5_cadena;
CREATE TRIGGER solo_insercion BEFORE UPDATE OR DELETE OR TRUNCATE ON c5_cadena
    FOR EACH STATEMENT EXECUTE FUNCTION prohibir_cambios();
DROP TRIGGER IF EXISTS solo_insercion ON c5_sello;
CREATE TRIGGER solo_insercion BEFORE UPDATE OR DELETE OR TRUNCATE ON c5_sello
    FOR EACH STATEMENT EXECUTE FUNCTION prohibir_cambios();
DROP TRIGGER IF EXISTS solo_insercion ON c5_custodiada;
CREATE TRIGGER solo_insercion BEFORE UPDATE OR DELETE OR TRUNCATE ON c5_custodiada
    FOR EACH STATEMENT EXECUTE FUNCTION prohibir_cambios();

-- Lo que ya estaba guardado antes de instalar C5 (de C3 y C4) entra a la cadena una vez,
-- tabla por tabla y en orden de llave. ON CONFLICT: ejecutar de nuevo no duplica.
DO $$
DECLARE
    t   record;
    f   record;
BEGIN
    FOR t IN SELECT tabla, claves FROM c5_custodiada ORDER BY orden LOOP
        FOR f IN EXECUTE format(
            'SELECT concat_ws(''|'', %s) AS ref, row_to_json(x)::text AS contenido FROM %I x ORDER BY %s',
            (SELECT string_agg(format('to_jsonb(x) ->> %L', c), ', ') FROM unnest(t.claves) c),
            t.tabla,
            (SELECT string_agg(format('%I', c), ', ') FROM unnest(t.claves) c))
        LOOP
            PERFORM c5_agregar_eslabon(t.tabla, f.ref, f.contenido);
        END LOOP;
    END LOOP;
END $$;

COMMIT;
