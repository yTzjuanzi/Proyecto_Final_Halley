package halley.c5;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import halley.c4.Json;

/**
 * Pone bajo custodia la evidencia original:
 *   1. los ocho archivos de datos/, byte por byte, con su SHA-256
 *   2. salida/evidencia.json de C1, texto exacto
 *   3. el mismo contenido en tablas: módulos, puertas, personas, accesos, alias,
 *      líneas leídas (con su estado), eventos y problemas
 *
 * Todo en UNA transacción: o queda todo o no queda nada. Cargar dos veces lo mismo
 * no duplica (las llaves y el SHA-256 lo impiden). Cada fila deja su eslabón en la
 * cadena por los triggers de db/003_c5.sql.
 */
final class Carga {

    record Resumen(int archivosNuevos, long integracion, boolean integracionNueva,
                   int registros, int eventos, int problemas, int personas) {}

    private Carga() {}

    static Resumen cargar(Connection c, Path datos, Path evidencia) throws Exception {
        if (!Files.isDirectory(datos)) throw new IllegalArgumentException("No existe la carpeta de datos: " + datos);
        if (!Files.exists(evidencia)) throw new IllegalArgumentException("No existe " + evidencia + ". Primero corra C1.");

        c.setAutoCommit(false);
        try {
            int archivos = archivos(c, datos);
            String texto = Files.readString(evidencia, StandardCharsets.UTF_8);
            String sha = BaseDatos.sha256(texto);

            Long existente = integracionCon(c, sha);
            if (existente != null) {
                c.commit();
                return new Resumen(archivos, existente, false, 0, 0, 0, 0);
            }
            Map<String, Object> ev = Json.leerObjeto(texto);
            long id = nuevaIntegracion(c, sha, Json.texto(ev, "fecha_caso"), texto);
            referencias(c, ev);
            Set<String> personas = personas(c, ev);
            int registros = registros(c, id, ev);
            int eventos = eventos(c, id, ev, personas);
            int problemas = problemas(c, id, ev);
            c.commit();
            return new Resumen(archivos, id, true, registros, eventos, problemas, personas.size());
        } catch (Exception e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    // ---------------------------------------------------------------- archivos

    private static int archivos(Connection c, Path datos) throws Exception {
        int nuevos = 0;
        try (PreparedStatement fuentes = c.prepareStatement("SELECT id, archivo FROM c5_fuente ORDER BY id");
             ResultSet rs = fuentes.executeQuery();
             PreparedStatement ins = c.prepareStatement(
                     "INSERT INTO c5_archivo (fuente, sha256, bytes, contenido) VALUES (?, ?, ?, ?)"
                     + " ON CONFLICT (fuente, sha256) DO NOTHING")) {
            while (rs.next()) {
                Path archivo = datos.resolve(rs.getString(2));
                if (!Files.exists(archivo)) throw new IllegalArgumentException("Falta el archivo " + archivo);
                byte[] bytes = Files.readAllBytes(archivo);
                ins.setString(1, rs.getString(1));
                ins.setString(2, BaseDatos.sha256(bytes));
                ins.setLong(3, bytes.length);
                ins.setBytes(4, bytes);
                nuevos += ins.executeUpdate();
            }
        }
        return nuevos;
    }

    private static Long integracionCon(Connection c, String sha) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("SELECT id FROM c5_integracion WHERE sha256 = ?")) {
            st.setString(1, sha);
            try (ResultSet rs = st.executeQuery()) {
                return rs.next() ? rs.getLong(1) : null;
            }
        }
    }

    private static long nuevaIntegracion(Connection c, String sha, String fecha, String texto) throws SQLException {
        try (PreparedStatement st = c.prepareStatement(
                "INSERT INTO c5_integracion (sha256, fecha_caso, contenido) VALUES (?, ?::date, ?) RETURNING id")) {
            st.setString(1, sha);
            st.setString(2, fecha);
            st.setString(3, texto);
            try (ResultSet rs = st.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    // -------------------------------------------------------- módulos y puertas

    private static void referencias(Connection c, Map<String, Object> ev) throws SQLException {
        try (PreparedStatement st = c.prepareStatement(
                "INSERT INTO c5_modulo (id, nombre, sensor_presencia) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")) {
            for (Object o : Json.lista(ev, "modulos")) {
                Map<String, Object> m = Json.comoObjeto(o);
                st.setString(1, Json.texto(m, "id"));
                st.setString(2, Json.texto(m, "nombre"));
                st.setBoolean(3, Boolean.TRUE.equals(m.get("sensor_presencia")));
                st.executeUpdate();
            }
        }
        try (PreparedStatement st = c.prepareStatement(
                "INSERT INTO c5_puerta (id, modulo_a, modulo_b, lector) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING")) {
            for (Object o : Json.lista(ev, "puertas")) {
                Map<String, Object> p = Json.comoObjeto(o);
                st.setString(1, Json.texto(p, "id"));
                st.setString(2, Json.texto(p, "a"));
                st.setString(3, Json.texto(p, "b"));
                st.setBoolean(4, Boolean.TRUE.equals(p.get("lector")));
                st.executeUpdate();
            }
        }
    }

    private static Set<String> personas(Connection c, Map<String, Object> ev) throws SQLException {
        Set<String> ids = new HashSet<>();
        try (PreparedStatement per = c.prepareStatement(
                     "INSERT INTO c5_persona (id, nombre, cargo, tarjeta) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING");
             PreparedStatement acc = c.prepareStatement(
                     "INSERT INTO c5_acceso (persona, puerta) VALUES (?, ?) ON CONFLICT DO NOTHING");
             PreparedStatement ali = c.prepareStatement(
                     "INSERT INTO c5_alias (persona, texto, confianza, motivo) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING")) {
            for (Object o : Json.lista(ev, "personas")) {
                Map<String, Object> p = Json.comoObjeto(o);
                String id = Json.texto(p, "id");
                ids.add(id);
                per.setString(1, id);
                per.setString(2, Json.texto(p, "nombre"));
                per.setString(3, Json.texto(p, "cargo"));
                per.setString(4, Json.texto(p, "tarjeta"));
                per.executeUpdate();
                for (Object puerta : Json.lista(p, "accesos")) {
                    acc.setString(1, id);
                    acc.setString(2, String.valueOf(puerta));
                    acc.executeUpdate();
                }
                for (Object a : Json.lista(p, "alias")) {
                    Map<String, Object> al = Json.comoObjeto(a);
                    ali.setString(1, id);
                    ali.setString(2, Json.texto(al, "texto"));
                    ali.setString(3, Json.texto(al, "confianza"));
                    ali.setString(4, Json.texto(al, "motivo"));
                    ali.executeUpdate();
                }
            }
        }
        return ids;
    }

    // ------------------------------------------------- líneas, eventos, problemas

    private static int registros(Connection c, long integracion, Map<String, Object> ev) throws SQLException {
        int n = 0;
        try (PreparedStatement st = c.prepareStatement("""
                INSERT INTO c5_registro (integracion, origen, fuente, linea, texto, estado, motivos)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb) ON CONFLICT DO NOTHING""")) {
            for (Object o : Json.lista(ev, "registros")) {
                Map<String, Object> r = Json.comoObjeto(o);
                st.setLong(1, integracion);
                st.setString(2, Json.texto(r, "origen"));
                st.setString(3, Json.texto(r, "fuente"));
                st.setInt(4, ((Number) r.get("linea")).intValue());
                st.setString(5, Json.texto(r, "texto"));
                st.setString(6, Json.texto(r, "estado"));
                st.setString(7, Json.escribir(Json.lista(r, "motivos")));
                n += st.executeUpdate();
            }
        }
        return n;
    }

    private static int eventos(Connection c, long integracion, Map<String, Object> ev, Set<String> personas)
            throws SQLException {
        int n = 0;
        try (PreparedStatement st = c.prepareStatement("""
                INSERT INTO c5_evento (integracion, id, fuente, tipo, t0, t1, persona, original, datos)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb) ON CONFLICT DO NOTHING""")) {
            for (Object o : Json.lista(ev, "eventos")) {
                Map<String, Object> e = Json.comoObjeto(o);
                String persona = persona(e);
                st.setLong(1, integracion);
                st.setString(2, Json.texto(e, "id"));
                st.setString(3, Json.texto(e, "fuente"));
                st.setString(4, Json.texto(e, "tipo"));
                st.setLong(5, ((Number) e.get("t0")).longValue());
                st.setLong(6, ((Number) e.get("t1")).longValue());
                st.setString(7, personas.contains(persona) ? persona : null);
                st.setString(8, Json.texto(e, "original"));
                st.setString(9, Json.escribir(e));
                n += st.executeUpdate();
            }
        }
        return n;
    }

    /** Quién aparece en el evento: el titular de la tarjeta, quien habla por radio o quien escribe. */
    private static String persona(Map<String, Object> e) {
        if (e.get("titular") instanceof String t) return t;
        for (String campo : List.of("hablante", "autor")) {
            Map<String, Object> ident = Json.comoObjeto(e.get(campo));
            if (ident != null && ident.get("persona") instanceof String p) return p;
        }
        return null;
    }

    private static int problemas(Connection c, long integracion, Map<String, Object> ev) throws SQLException {
        int n = 0;
        try (PreparedStatement st = c.prepareStatement("""
                INSERT INTO c5_problema (integracion, id, tipo, severidad, descripcion, eventos, origenes)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, ?::jsonb) ON CONFLICT DO NOTHING""")) {
            for (Object o : Json.lista(ev, "problemas")) {
                Map<String, Object> p = new LinkedHashMap<>(Json.comoObjeto(o));
                st.setLong(1, integracion);
                st.setString(2, Json.texto(p, "id"));
                st.setString(3, Json.texto(p, "tipo"));
                st.setString(4, Json.texto(p, "severidad"));
                st.setString(5, Json.texto(p, "descripcion"));
                st.setString(6, Json.escribir(Json.lista(p, "eventos")));
                st.setString(7, Json.escribir(Json.lista(p, "origenes")));
                n += st.executeUpdate();
            }
        }
        return n;
    }
}
