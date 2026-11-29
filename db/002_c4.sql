-- C4: investigadores, consultas, respuestas, suscripciones y alertas.
-- Requiere db/001_c3.sql (usa su función prohibir_cambios).
-- Se puede ejecutar varias veces sin borrar datos.
BEGIN;

-- 1. Quién consulta. Se crea la primera vez que un investigador se conecta.
CREATE TABLE IF NOT EXISTS c4_investigador (
    nombre          text        PRIMARY KEY,
    primer_ingreso  timestamptz NOT NULL DEFAULT clock_timestamp()
);

-- 2. Una respuesta del motor lógico (C2) para una pregunta y UNA evidencia.
--    La llave (huella, clave) dice en la base lo que C4 garantiza: la misma
--    pregunta con la misma evidencia tiene una sola respuesta.
CREATE TABLE IF NOT EXISTS c4_respuesta (
    huella      text  NOT NULL,              -- SHA-256 de la instantánea de evidencia
    clave       text  NOT NULL,              -- la pregunta normalizada (JSON)
    veredicto   text  NOT NULL,              -- si | no | no_se_puede_saber | pregunta_no_valida
    respuesta   text  NOT NULL,              -- la línea exacta que escribió Prolog
    PRIMARY KEY (huella, clave)
);

-- 3. Cada vez que un investigador pregunta. "version_evidencia" es la última
--    versión de resultado_vivo (C3) que se incluyó; 0 = solo los archivos.
CREATE TABLE IF NOT EXISTS c4_consulta (
    id                 text        PRIMARY KEY,                 -- lo genera C4
    investigador       text        NOT NULL REFERENCES c4_investigador (nombre),
    pregunta           jsonb       NOT NULL,
    version_evidencia  bigint      NOT NULL CHECK (version_evidencia >= 0),
    huella             text        NOT NULL,
    clave              text        NOT NULL,
    recibida_en        timestamptz NOT NULL,
    FOREIGN KEY (huella, clave) REFERENCES c4_respuesta (huella, clave)
);

-- 4. "Avíseme si cambia": nace de una consulta y pertenece a su investigador.
CREATE TABLE IF NOT EXISTS c4_suscripcion (
    id            text        PRIMARY KEY,
    consulta_id   text        NOT NULL UNIQUE REFERENCES c4_consulta (id),
    creada_en     timestamptz NOT NULL DEFAULT clock_timestamp()
);

-- 5. Cancelar no borra la suscripción: deja una fila aparte.
CREATE TABLE IF NOT EXISTS c4_cancelacion (
    suscripcion_id  text        PRIMARY KEY REFERENCES c4_suscripcion (id),
    cancelada_en    timestamptz NOT NULL DEFAULT clock_timestamp()
);

-- 6. La respuesta de una pregunta suscrita cambió con evidencia nueva.
CREATE TABLE IF NOT EXISTS c4_alerta (
    id                text        PRIMARY KEY,
    suscripcion_id    text        NOT NULL REFERENCES c4_suscripcion (id),
    version_anterior  bigint      NOT NULL,
    version_nueva     bigint      NOT NULL CHECK (version_nueva > version_anterior),
    huella            text        NOT NULL,
    clave             text        NOT NULL,
    mensaje           text        NOT NULL,          -- lo que se le envía al investigador
    creada_en         timestamptz NOT NULL,
    FOREIGN KEY (huella, clave) REFERENCES c4_respuesta (huella, clave)
);

-- 7. Cuándo le llegó la alerta al investigador (puede estar desconectado).
CREATE TABLE IF NOT EXISTS c4_entrega (
    alerta_id     text        PRIMARY KEY REFERENCES c4_alerta (id),
    entregada_en  timestamptz NOT NULL DEFAULT clock_timestamp()
);

-- Vistas de apoyo
CREATE OR REPLACE VIEW c4_suscripcion_activa AS
SELECT s.id, c.investigador, c.pregunta, s.creada_en,
       coalesce(ult.version_nueva, c.version_evidencia) AS version,
       r.respuesta
  FROM c4_suscripcion s
  JOIN c4_consulta c ON c.id = s.consulta_id
  LEFT JOIN LATERAL (
        SELECT a.version_nueva, a.huella, a.clave
          FROM c4_alerta a
         WHERE a.suscripcion_id = s.id
         ORDER BY a.version_nueva DESC
         LIMIT 1) ult ON true
  JOIN c4_respuesta r ON r.huella = coalesce(ult.huella, c.huella)
                     AND r.clave  = coalesce(ult.clave,  c.clave)
 WHERE NOT EXISTS (SELECT 1 FROM c4_cancelacion x WHERE x.suscripcion_id = s.id);

CREATE OR REPLACE VIEW c4_alerta_pendiente AS
SELECT a.id, c.investigador, a.mensaje, a.creada_en
  FROM c4_alerta a
  JOIN c4_suscripcion s ON s.id = a.suscripcion_id
  JOIN c4_consulta c ON c.id = s.consulta_id
 WHERE NOT EXISTS (SELECT 1 FROM c4_entrega e WHERE e.alerta_id = a.id);

-- Igual que en C3: estas tablas son de solo inserción.
DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['c4_investigador','c4_respuesta','c4_consulta','c4_suscripcion',
                             'c4_cancelacion','c4_alerta','c4_entrega'] LOOP
        EXECUTE format('DROP TRIGGER IF EXISTS solo_insercion ON %I', t);
        EXECUTE format('CREATE TRIGGER solo_insercion BEFORE UPDATE OR DELETE OR TRUNCATE ON %I
                        FOR EACH STATEMENT EXECUTE FUNCTION prohibir_cambios()', t);
    END LOOP;
END $$;

COMMIT;
