package halley.c4;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.LinkedBlockingDeque;

/**
 * Registro en PostgreSQL (tablas de db/002_c4.sql).
 *
 * Quien atiende al investigador NO espera a la base: deja la escritura en una
 * cola y sigue. Un solo hilo escribe en orden (las llaves foráneas lo exigen).
 * Si la base falla, reintenta la MISMA escritura hasta que funcione; como cada
 * fila tiene un id generado por Java y se usa ON CONFLICT DO NOTHING,
 * reintentar nunca duplica.
 */
public final class RegistroPostgres implements Registro {

    @FunctionalInterface
    private interface Escritura {
        void ejecutar(Connection c) throws SQLException;
    }

    private final Config config;
    private final BlockingDeque<Escritura> cola = new LinkedBlockingDeque<>();
    private final Thread escritor;
    private Connection conexion;    // solo la usa el hilo escritor

    public RegistroPostgres(Config config) {
        this.config = config;
        this.escritor = Thread.ofPlatform().daemon().name("c4-registro").start(this::escribir);
    }

    // ------------------------------------------------------------ escrituras

    @Override
    public void consulta(String id, String investigador, Consultas.Resultado r) {
        Instant ahora = Instant.now();
        cola.add(c -> transaccion(c, () -> {
            investigador(c, investigador);
            respuesta(c, r.evidencia().huella(), r.pregunta(), r.respuesta());
            try (PreparedStatement st = c.prepareStatement("""
                    INSERT INTO c4_consulta (id, investigador, pregunta, version_evidencia, huella, clave,
                                             recibida_en, modo, correcciones_hasta)
                    VALUES (?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING""")) {
                st.setString(1, id);
                st.setString(2, investigador);
                st.setString(3, r.pregunta().clave());
                st.setLong(4, r.evidencia().version());
                st.setString(5, r.evidencia().huella());
                st.setString(6, r.pregunta().clave());
                st.setTimestamp(7, Timestamp.from(ahora));
                st.setString(8, r.evidencia().modo().texto());
                st.setLong(9, r.evidencia().correcciones());
                st.executeUpdate();
            }
        }));
    }

    @Override
    public void suscripcion(Suscripcion s, String idConsulta) {
        cola.add(c -> actualizar(c, "INSERT INTO c4_suscripcion (id, consulta_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                s.id(), idConsulta));
    }

    @Override
    public void cancelacion(String idSuscripcion) {
        cola.add(c -> actualizar(c, "INSERT INTO c4_cancelacion (suscripcion_id) VALUES (?) ON CONFLICT DO NOTHING",
                idSuscripcion));
    }

    @Override
    public void alerta(Alerta a) {
        cola.add(c -> transaccion(c, () -> {
            respuesta(c, a.evidencia().huella(), a.suscripcion().pregunta(), a.nueva());
            try (PreparedStatement st = c.prepareStatement("""
                    INSERT INTO c4_alerta (id, suscripcion_id, version_anterior, version_nueva,
                                           huella, clave, mensaje, creada_en)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING""")) {
                st.setString(1, a.id());
                st.setString(2, a.suscripcion().id());
                st.setLong(3, a.versionAnterior());
                st.setLong(4, a.evidencia().version());
                st.setString(5, a.evidencia().huella());
                st.setString(6, a.suscripcion().pregunta().clave());
                st.setString(7, Json.escribir(a.aJson()));
                st.setTimestamp(8, Timestamp.from(a.creada()));
                st.executeUpdate();
            }
        }));
    }

    @Override
    public void entrega(String idAlerta, String investigador) {
        cola.add(c -> actualizar(c, "INSERT INTO c4_entrega (alerta_id) VALUES (?) ON CONFLICT DO NOTHING", idAlerta));
    }

    private static void investigador(Connection c, String nombre) throws SQLException {
        actualizar(c, "INSERT INTO c4_investigador (nombre) VALUES (?) ON CONFLICT DO NOTHING", nombre);
    }

    private static void respuesta(Connection c, String huella, Pregunta p, Respuesta r) throws SQLException {
        actualizar(c, """
                INSERT INTO c4_respuesta (huella, clave, veredicto, respuesta)
                VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING""",
                huella, p.clave(), r.veredicto(), r.json());
    }

    private static void actualizar(Connection c, String sql, String... valores) throws SQLException {
        try (PreparedStatement st = c.prepareStatement(sql)) {
            for (int i = 0; i < valores.length; i++) st.setString(i + 1, valores[i]);
            st.executeUpdate();
        }
    }

    @FunctionalInterface
    private interface Pasos {
        void ejecutar() throws SQLException;
    }

    private static void transaccion(Connection c, Pasos pasos) throws SQLException {
        c.setAutoCommit(false);
        try {
            pasos.ejecutar();
            c.commit();
        } catch (SQLException e) {
            try { c.rollback(); } catch (SQLException ignorada) { /* conexión caída */ }
            throw e;
        } finally {
            try { c.setAutoCommit(true); } catch (SQLException ignorada) { /* conexión caída */ }
        }
    }

    /** Hilo escritor: toma la primera escritura y no la suelta hasta que se guarde. */
    private void escribir() {
        while (true) {
            Escritura e;
            try {
                e = cola.takeFirst();
            } catch (InterruptedException ex) {
                return;
            }
            boolean avisado = false;
            while (true) {
                try {
                    e.ejecutar(conexion());
                    if (avisado) System.out.println("[c4] la base volvió; se guardó lo pendiente");
                    break;
                } catch (SQLException ex) {
                    if (!avisado) {
                        System.err.println("[c4] no se pudo guardar en la base (" + ex.getMessage()
                                + "). Se reintenta; pendientes: " + (cola.size() + 1));
                        avisado = true;
                    }
                    cerrar();
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException ie) {
                        return;
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------- lecturas

    @Override
    public List<SuscripcionGuardada> suscripcionesActivas() throws SQLException {
        List<SuscripcionGuardada> lista = new ArrayList<>();
        try (Connection c = nuevaConexion();
             PreparedStatement st = c.prepareStatement(
                     "SELECT id, investigador, pregunta::text, version, respuesta FROM c4_suscripcion_activa ORDER BY creada_en");
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                lista.add(new SuscripcionGuardada(rs.getString(1), rs.getString(2),
                        Pregunta.desdeJson(Json.leerObjeto(rs.getString(3))), rs.getLong(4), rs.getString(5)));
            }
        }
        return lista;
    }

    @Override
    public List<AlertaGuardada> alertasPendientes() throws SQLException {
        List<AlertaGuardada> lista = new ArrayList<>();
        try (Connection c = nuevaConexion();
             PreparedStatement st = c.prepareStatement(
                     "SELECT id, investigador, mensaje FROM c4_alerta_pendiente ORDER BY creada_en");
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) lista.add(new AlertaGuardada(rs.getString(1), rs.getString(2), rs.getString(3)));
        }
        return lista;
    }

    // ------------------------------------------------------------ conexión

    private Connection conexion() throws SQLException {
        if (conexion == null || conexion.isClosed()) conexion = nuevaConexion();
        return conexion;
    }

    private Connection nuevaConexion() throws SQLException {
        return DriverManager.getConnection(config.bdUrl(), config.bdUsuario(), config.bdClave());
    }

    private void cerrar() {
        try {
            if (conexion != null) conexion.close();
        } catch (SQLException ignorada) {
            // ya estaba caída
        }
        conexion = null;
    }

    /** Espera un momento a que se vacíe la cola (al cerrar C4). */
    @Override
    public void close() {
        long limite = System.currentTimeMillis() + 5000;
        while (!cola.isEmpty() && System.currentTimeMillis() < limite) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                break;
            }
        }
        if (!cola.isEmpty()) System.err.println("[c4] quedaron " + cola.size() + " escrituras sin guardar");
        escritor.interrupt();
    }
}
