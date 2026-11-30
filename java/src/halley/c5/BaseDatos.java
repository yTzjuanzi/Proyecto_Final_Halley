package halley.c5;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HexFormat;

import halley.c4.Config;

/** Conexión a PostgreSQL con el mismo formato de texto que usan los triggers de C5. */
final class BaseDatos {

    private BaseDatos() {}

    static Connection abrir(Config config) throws SQLException {
        Connection c = DriverManager.getConnection(config.bdUrl(), config.bdUsuario(), config.bdClave());
        try (Statement st = c.createStatement()) {
            // Así row_to_json da exactamente el mismo texto que vio el trigger al sellar.
            st.execute("SET TIME ZONE 'UTC'");
            st.execute("SET bytea_output = 'hex'");
        }
        return c;
    }

    static String sha256(byte[] datos) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(datos));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String sha256(String texto) {
        return sha256(texto.getBytes(StandardCharsets.UTF_8));
    }
}
