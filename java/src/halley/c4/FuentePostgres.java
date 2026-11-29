package halley.c4;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Los archivos de C1 más los eventos en vivo que C3 guardó en PostgreSQL.
 *
 * La versión es resultado_vivo.version: C3 la asigna en el orden en que
 * incorpora cada lectura (una a la vez) y avisa con NOTIFY evidencia_nueva.
 * La versión V contiene exactamente los eventos con version <= V, así que una
 * instantánea se puede reconstruir siempre igual desde la base.
 *
 * Solo lee: C4 nunca escribe en las tablas de C3.
 */
public class FuentePostgres extends FuenteArchivo {

    private final Config config;
    private Connection conexion;   // la usa un solo hilo (el vigilante)

    public FuentePostgres(Config config) throws Exception {
        super(config.evidencia(), config.carpetaTrabajo());
        this.config = config;
    }

    @Override
    public long ultimaVersion() throws SQLException {
        try (PreparedStatement st = conexion().prepareStatement(
                "SELECT coalesce(max(version), 0) FROM resultado_vivo");
             ResultSet rs = st.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException e) {
            cerrar();              // la próxima vez se vuelve a conectar
            throw e;
        }
    }

    @Override
    public Instantanea construir(long version) throws Exception {
        List<Map<String, Object>> vivos = new ArrayList<>();
        try (PreparedStatement st = conexion().prepareStatement("""
                SELECT e.datos::text
                  FROM resultado_vivo r
                  JOIN evento_vivo e ON e.seq = r.seq
                 WHERE r.version <= ?
                 ORDER BY r.version""")) {
            st.setLong(1, version);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) vivos.add(Json.leerObjeto(rs.getString(1)));
            }
        } catch (SQLException e) {
            cerrar();
            throw e;
        }
        return Instantanea.crear(version, base, vivos, carpeta);
    }

    @Override
    public String descripcion() {
        return "archivos + eventos en vivo de PostgreSQL (" + config.bdUrl() + ")";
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
