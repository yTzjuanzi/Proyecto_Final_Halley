-- C6: el informe del caso.
-- Requiere db/001_c3.sql, db/002_c4.sql y db/003_c5.sql. Se puede ejecutar varias veces.
--
--   c6_expediente()  devuelve en UN documento JSON todo lo que va en el informe, leído en
--                    una sola consulta (una sola foto de la base: nada cambia a mitad).
--   c6_informe       cada informe generado queda guardado, con su SHA-256 y hasta qué
--                    punto de la evidencia llegó. También entra a la cadena de C5.
BEGIN;

CREATE OR REPLACE FUNCTION c6_expediente() RETURNS json
LANGUAGE sql STABLE AS $$
WITH integ AS (
    SELECT id, sha256, fecha_caso FROM c5_integracion ORDER BY id DESC LIMIT 1
)
SELECT json_build_object(
    'caso', (SELECT json_build_object('fecha', fecha_caso::text, 'integracion', id, 'sha256', sha256) FROM integ),

    -- Hasta dónde llega el informe.
    'corte', json_build_object(
        'version',    (SELECT coalesce(max(version), 0) FROM resultado_vivo),
        'correccion', (SELECT coalesce(max(id), 0) FROM c5_correccion),
        'eslabon',    (SELECT coalesce(max(n), 0) FROM c5_cadena)),

    -- Línea de tiempo integrada por C1 (archivos).
    'eventos', (SELECT coalesce(json_agg(json_build_object(
                    'id', e.id, 'fuente', e.fuente, 'tipo', e.tipo,
                    'hora', e.datos->>'nominal', 'precision', e.datos->>'precision',
                    'persona', p.nombre, 'original', e.original,
                    'notas', coalesce(e.datos->'notas', '[]'::jsonb))
                  ORDER BY e.t0, e.id), '[]'::json)
                  FROM c5_evento e
                  JOIN integ i ON i.id = e.integracion
                  LEFT JOIN c5_persona p ON p.id = e.persona),

    -- Lecturas en vivo que C3 incorporó.
    'vivos', (SELECT coalesce(json_agg(json_build_object(
                  'version', r.version, 'id', v.datos->>'id', 'fuente', v.datos->>'fuente',
                  'hora', v.datos->>'nominal', 'original', v.datos->>'original')
                ORDER BY r.version), '[]'::json)
                FROM evento_vivo v JOIN resultado_vivo r ON r.seq = v.seq),

    -- Problemas de las fuentes (C1) y líneas que no se usaron, con su motivo.
    'problemas', (SELECT coalesce(json_agg(json_build_object(
                      'id', pr.id, 'tipo', pr.tipo, 'severidad', pr.severidad,
                      'descripcion', pr.descripcion, 'eventos', pr.eventos)
                    ORDER BY pr.id), '[]'::json)
                    FROM c5_problema pr JOIN integ i ON i.id = pr.integracion),
    'descartados', (SELECT coalesce(json_agg(json_build_object(
                        'origen', r.origen, 'texto', r.texto, 'motivos', r.motivos)
                      ORDER BY r.fuente, r.linea), '[]'::json)
                      FROM c5_registro r JOIN integ i ON i.id = r.integracion
                     WHERE r.estado = 'descartado'),
    'registros', (SELECT coalesce(json_agg(json_build_object('estado', estado, 'cantidad', n) ORDER BY estado), '[]'::json)
                    FROM (SELECT r.estado, count(*) AS n FROM c5_registro r
                            JOIN integ i ON i.id = r.integracion GROUP BY r.estado) x),

    -- Lecturas en vivo que C3 no usó (duplicadas o descartadas) y envíos en conflicto.
    'no_usadas', (SELECT coalesce(json_agg(json_build_object(
                      'version', r.version, 'mensaje', l.id_mensaje,
                      'estado', r.estado, 'motivo', r.motivo)
                    ORDER BY r.version), '[]'::json)
                    FROM resultado_vivo r JOIN lectura_viva l ON l.seq = r.seq
                   WHERE r.estado <> 'usada'),
    'conflictos', (SELECT count(*) FROM conflicto_envio),

    -- Correcciones de las agencias (C5).
    'correcciones', (SELECT coalesce(json_agg(json_build_object(
                         'id', k.id, 'agencia', k.agencia, 'tipo', k.tipo, 'fuente', k.fuente,
                         'filtro', k.filtro, 'evento', k.evento, 'segundos', k.segundos,
                         'motivo', k.motivo,
                         'fecha', to_char(k.registrada_en AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS'))
                       ORDER BY k.id), '[]'::json)
                       FROM c5_correccion k),

    -- Preguntas de los investigadores (C4) y la respuesta exacta de Prolog (C2).
    'consultas', (SELECT coalesce(json_agg(json_build_object(
                      'id', c.id, 'investigador', c.investigador,
                      'recibida', to_char(c.recibida_en AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS'),
                      'version', c.version_evidencia, 'modo', c.modo,
                      'correcciones', c.correcciones_hasta, 'huella', c.huella,
                      'pregunta', c.pregunta, 'veredicto', r.veredicto,
                      'respuesta', r.respuesta::json)
                    ORDER BY c.recibida_en, c.id), '[]'::json)
                    FROM c4_consulta c
                    JOIN c4_respuesta r ON r.huella = c.huella AND r.clave = c.clave),
    'alertas', (SELECT count(*) FROM c4_alerta),

    -- Custodia (C5).
    'custodia', json_build_object(
        'eslabones', (SELECT count(*) FROM c5_cadena),
        'sello', (SELECT json_build_object('n', s.n, 'hash', s.hash,
                         'fecha', to_char(s.sellado_en AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS'))
                    FROM c5_sello s ORDER BY s.n DESC LIMIT 1))
)
$$;

-- Cada informe generado. El SHA-256 lo calcula la base al guardarlo.
CREATE TABLE IF NOT EXISTS c6_informe (
    id                bigserial   PRIMARY KEY,
    solicitado_por    text        NOT NULL CHECK (solicitado_por <> ''),
    generado_en       timestamptz NOT NULL DEFAULT clock_timestamp(),
    version_hasta     bigint      NOT NULL,
    correccion_hasta  bigint      NOT NULL,
    eslabon_hasta     bigint      NOT NULL,
    sha256            text        NOT NULL,
    contenido         text        NOT NULL
);

CREATE OR REPLACE FUNCTION c6_calcular_sha() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    NEW.sha256 := encode(sha256(convert_to(NEW.contenido, 'UTF8')), 'hex');
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS c6_sha ON c6_informe;
CREATE TRIGGER c6_sha BEFORE INSERT ON c6_informe
    FOR EACH ROW EXECUTE FUNCTION c6_calcular_sha();

DROP TRIGGER IF EXISTS solo_insercion ON c6_informe;
CREATE TRIGGER solo_insercion BEFORE UPDATE OR DELETE OR TRUNCATE ON c6_informe
    FOR EACH STATEMENT EXECUTE FUNCTION prohibir_cambios();

-- El informe también queda bajo la custodia de C5.
INSERT INTO c5_custodiada (tabla, claves, orden) VALUES ('c6_informe', '{id}', 24)
ON CONFLICT DO NOTHING;
DROP TRIGGER IF EXISTS c5_cadena ON c6_informe;
CREATE TRIGGER c5_cadena AFTER INSERT ON c6_informe
    FOR EACH ROW EXECUTE FUNCTION c5_encadenar('id');

-- Guarda un informe y devuelve "id sha256".
CREATE OR REPLACE FUNCTION c6_registrar(p_solicita text, p_version bigint, p_correccion bigint,
                                        p_eslabon bigint, p_contenido text)
RETURNS text LANGUAGE sql AS $$
    INSERT INTO c6_informe (solicitado_por, version_hasta, correccion_hasta, eslabon_hasta, sha256, contenido)
    VALUES (p_solicita, p_version, p_correccion, p_eslabon, '', p_contenido)
    RETURNING id || ' ' || sha256;
$$;

COMMIT;
