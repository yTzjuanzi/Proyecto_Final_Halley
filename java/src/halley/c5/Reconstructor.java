package halley.c5;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import halley.c4.Config;
import halley.c4.FuentePostgres;
import halley.c4.Instantanea;
import halley.c4.Json;
import halley.c4.Modo;
import halley.c4.Motor;
import halley.c4.Pregunta;
import halley.c4.Respuesta;

/**
 * Reconstruye una respuesta pasada usando SOLO la base de datos:
 *
 *   1. lee la consulta (c4_consulta): pregunta, versión, modo y hasta qué corrección
 *   2. arma otra vez la evidencia: integración de C1 (c5_integracion) + eventos en vivo
 *      de C3 hasta esa versión + correcciones de C5 hasta ese número
 *   3. comprueba que la huella sea la misma que se registró (misma evidencia)
 *   4. le vuelve a preguntar a Prolog y compara la respuesta, texto por texto,
 *      con la que se le dio al investigador (c4_respuesta)
 */
final class Reconstructor {

    record Consulta(String id, String investigador, Pregunta pregunta, long version, Modo modo,
                    long correcciones, String huella, String respuesta, String recibida) {}

    record Resultado(Consulta consulta, boolean mismaEvidencia, boolean mismaRespuesta,
                     Instantanea evidencia, String respuestaNueva) {}

    private final Connection c;
    private final Config config;
    private final Motor motor;
    private final Map<Long, Map<String, Object>> integraciones = new LinkedHashMap<>();

    Reconstructor(Connection c, Config config, Motor motor) throws SQLException {
        this.c = c;
        this.config = config;
        this.motor = motor;
        try (PreparedStatement st = c.prepareStatement("SELECT id, contenido FROM c5_integracion ORDER BY id DESC");
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) integraciones.put(rs.getLong(1), Json.leerObjeto(rs.getString(2)));
        }
        if (integraciones.isEmpty()) throw new IllegalStateException("C5 todavía no custodia la evidencia de C1 (corra: cargar)");
    }

    List<Consulta> consultas(String id) throws SQLException {
        List<Consulta> lista = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement("""
                SELECT c.id, c.investigador, c.pregunta::text, c.version_evidencia, c.modo,
                       c.correcciones_hasta, c.huella, r.respuesta, c.recibida_en::text
                  FROM c4_consulta c
                  JOIN c4_respuesta r ON r.huella = c.huella AND r.clave = c.clave
                 WHERE ?::text IS NULL OR c.id = ?::text
                 ORDER BY c.recibida_en""")) {
            st.setString(1, id);
            st.setString(2, id);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    lista.add(new Consulta(rs.getString(1), rs.getString(2),
                            Pregunta.desdeJson(Json.leerObjeto(rs.getString(3))), rs.getLong(4),
                            Modo.desde(rs.getString(5)), rs.getLong(6), rs.getString(7), rs.getString(8),
                            rs.getString(9)));
                }
            }
        }
        return lista;
    }

    Resultado reconstruir(Consulta q) throws Exception {
        List<Map<String, Object>> vivos = FuentePostgres.vivos(c, q.version());
        List<Correccion> correcciones = q.modo() == Modo.CORREGIDA && q.correcciones() > 0
                ? Correccion.leer(c, q.correcciones()) : List.of();

        // La integración usada es la que da la misma huella (casi siempre, la única).
        Instantanea evidencia = null;
        for (Map<String, Object> base : integraciones.values()) {
            evidencia = Instantanea.crear(q.version(), q.modo(), q.correcciones(), base, vivos, correcciones,
                    config.carpetaTrabajo());
            if (evidencia.huella().equals(q.huella())) break;
        }
        boolean mismaEvidencia = evidencia != null && evidencia.huella().equals(q.huella());
        if (!mismaEvidencia) return new Resultado(q, false, false, evidencia, null);

        Respuesta r = motor.responder(q.pregunta(), evidencia);
        return new Resultado(q, true, r.json().equals(q.respuesta()), evidencia, r.json());
    }
}
