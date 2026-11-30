package halley.c4;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import halley.c5.Correccion;

/**
 * La evidencia desde PostgreSQL:
 *   - la integración de C1, tal como C5 la guardó (c5_integracion); si C5 todavía
 *     no la cargó, se usa salida/evidencia.json
 *   - los eventos en vivo que guardó C3 (evento_vivo)
 *   - las correcciones de las agencias (c5_correccion), solo en modo CORREGIDA
 *
 * La versión es resultado_vivo.version: C3 la asigna en el orden en que
 * incorpora cada lectura (una a la vez). La versión V contiene exactamente los
 * eventos con version <= V, así que una instantánea se puede reconstruir
 * siempre igual desde la base.
 *
 * Solo lee: C4 nunca escribe en las tablas de C3 ni de C5.
 */
public class FuentePostgres extends FuenteArchivo {

    private final Config config;
    private final String origenBase;
    private Connection conexion;   // la usa un solo hilo (el vigilante)

    public FuentePostgres(Config config) throws Exception {
        this(config, leerBase(config));
    }

    private FuentePostgres(Config config, Base base) {
        super(base.evidencia(), config.carpetaTrabajo());
        this.config = config;
        this.origenBase = base.origen();
    }

    private record Base(Map<String, Object> evidencia, String origen) {}

    /** La última integración custodiada por C5; si no hay, el archivo de C1. */
    private static Base leerBase(Config config) throws Exception {
        try (Connection c = DriverManager.getConnection(config.bdUrl(), config.bdUsuario(), config.bdClave());
             PreparedStatement st = c.prepareStatement(
                     "SELECT id, contenido FROM c5_integracion ORDER BY id DESC LIMIT 1");
             ResultSet rs = st.executeQuery()) {
            if (rs.next()) {
                return new Base(Json.leerObjeto(rs.getString(2)), "integración " + rs.getLong(1) + " custodiada por C5");
            }
        } catch (SQLException e) {
            // C5 no está instalado o la base no responde: se usa el archivo.
        }
        if (!Files.exists(config.evidencia())) {
            throw new java.io.IOException("No existe " + config.evidencia() + ". Primero corra el integrador de C1.");
        }
        return new Base(Json.leerObjeto(Files.readString(config.evidencia(), StandardCharsets.UTF_8)),
                config.evidencia().getFileName() + " (C5 todavía no la custodia)");
    }

    @Override
    public long ultimaVersion() throws SQLException {
        return numero("SELECT coalesce(max(version), 0) FROM resultado_vivo");
    }

    @Override
    public long ultimaCorreccion() throws SQLException {
        return numero("SELECT CASE WHEN to_regclass('c5_correccion') IS NULL THEN 0"
                + " ELSE (SELECT coalesce(max(id), 0) FROM c5_correccion) END");
    }

    @Override
    public Instantanea construir(long version, Modo modo, long correccionesHasta) throws Exception {
        try {
            List<Map<String, Object>> vivos = vivos(conexion(), version);
            List<Correccion> correcciones = modo == Modo.CORREGIDA && correccionesHasta > 0
                    ? Correccion.leer(conexion(), correccionesHasta) : List.of();
            return Instantanea.crear(version, modo, correccionesHasta, base, vivos, correcciones, carpeta);
        } catch (SQLException e) {
            cerrar();
            throw e;
        }
    }

    /** Los eventos en vivo hasta esa versión, en el orden en que C3 los incorporó. */
    public static List<Map<String, Object>> vivos(Connection c, long version) throws SQLException {
        List<Map<String, Object>> vivos = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement("""
                SELECT e.datos::text
                  FROM resultado_vivo r
                  JOIN evento_vivo e ON e.seq = r.seq
                 WHERE r.version <= ?
                 ORDER BY r.version""")) {
            st.setLong(1, version);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) vivos.add(Json.leerObjeto(rs.getString(1)));
            }
        }
        return vivos;
    }

    @Override
    public String descripcion() {
        return origenBase + " + eventos en vivo de PostgreSQL (" + config.bdUrl() + ")";
    }

    private long numero(String sql) throws SQLException {
        try (PreparedStatement st = conexion().prepareStatement(sql);
             ResultSet rs = st.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException e) {
            cerrar();              // la próxima vez se vuelve a conectar
            throw e;
        }
    }

    private Connection conexion() throws SQLException {
        if (conexion == null || conexion.isClosed()) {
            conexion = DriverManager.getConnection(config.bdUrl(), config.bdUsuario(), config.bdClave());
            conexion.setReadOnly(true);
        }
        return conexion;
    }

    private void cerrar() {
        try {
            if (conexion != null) conexion.close();
        } catch (SQLException ignorada) {
            // ya estaba caída
        }
        conexion = null;
    }
}
