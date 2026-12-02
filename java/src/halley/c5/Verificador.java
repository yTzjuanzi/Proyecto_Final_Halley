package halley.c5;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Comprueba que nadie alteró la evidencia. No confía en lo que la base dice de sí
 * misma: Java vuelve a calcular cada SHA-256.
 *
 *   1. CADENA: cada eslabón debe apuntar al anterior y su hash debe ser
 *      SHA-256(anterior | tabla | ref | contenido). Si alguien cambia un eslabón, se nota.
 *   2. FILAS: cada fila custodiada debe tener su eslabón, y el SHA-256 de su contenido
 *      actual debe ser el que quedó sellado. Detecta filas cambiadas, borradas o
 *      metidas sin pasar por los triggers.
 *   3. SELLOS: el archivo de sellos vive FUERA de la base. Si alguien con acceso total
 *      rehace la cadena entera, los hashes ya no coinciden con los sellos que guardaron
 *      las agencias.
 */
final class Verificador {

    record Hallazgo(String tipo, String tabla, String ref, String detalle) {}

    record Informe(long eslabones, Map<String, Integer> filasPorTabla, int sellosRevisados,
                   List<Hallazgo> hallazgos) {
        boolean integra() {
            return hallazgos.isEmpty();
        }
    }

    private record Eslabon(long n, String tabla, String ref, String contenido, String anterior, String hash) {}

    private Verificador() {}

    static Informe verificar(Connection c, Path archivoSellos) throws Exception {
        List<Hallazgo> hallazgos = new ArrayList<>();
        List<Eslabon> cadena = cadena(c);

        // 1. La cadena, eslabón por eslabón.
        String anterior = "genesis";
        Map<String, Map<String, Eslabon>> porTabla = new HashMap<>();
        Map<Long, String> hashPorN = new HashMap<>();
        for (Eslabon e : cadena) {
            if (!e.anterior().equals(anterior)) {
                hallazgos.add(new Hallazgo("cadena_rota", e.tabla(), e.ref(),
                        "el eslabón " + e.n() + " no apunta al anterior"));
            }
            String esperado = BaseDatos.sha256(e.anterior() + "|" + e.tabla() + "|" + e.ref() + "|" + e.contenido());
            if (!esperado.equals(e.hash())) {
                hallazgos.add(new Hallazgo("eslabon_alterado", e.tabla(), e.ref(),
                        "el hash del eslabón " + e.n() + " no corresponde a su contenido"));
            }
            anterior = e.hash();
            porTabla.computeIfAbsent(e.tabla(), k -> new HashMap<>()).put(e.ref(), e);
            hashPorN.put(e.n(), e.hash());
        }

        // 2. Cada fila de cada tabla custodiada contra su eslabón.
        Map<String, Integer> filas = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> t : custodiadas(c).entrySet()) {
            String tabla = t.getKey();
            Map<String, Eslabon> sellados = new HashMap<>(porTabla.getOrDefault(tabla, Map.of()));
            int n = 0;
            try (PreparedStatement st = c.prepareStatement(consultaFilas(tabla, t.getValue()));
                 ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    n++;
                    String ref = rs.getString(1);
                    String contenido = BaseDatos.sha256(rs.getString(2));
                    Eslabon e = sellados.remove(ref);
                    if (e == null) {
                        hallazgos.add(new Hallazgo("fila_sin_sello", tabla, ref,
                                "la fila no pasó por la cadena (¿se desactivó un trigger?)"));
                    } else if (!e.contenido().equals(contenido)) {
                        hallazgos.add(new Hallazgo("fila_alterada", tabla, ref,
                                "el contenido cambió después de sellarse (eslabón " + e.n() + ")"));
                    }
                }
            }
            for (Eslabon faltante : sellados.values()) {
                hallazgos.add(new Hallazgo("fila_borrada", tabla, faltante.ref(),
                        "estaba sellada en el eslabón " + faltante.n() + " y ya no existe"));
            }
            filas.put(tabla, n);
        }

        // 3. Sellos: los de la base y los del archivo externo.
        int sellos = 0;
        try (PreparedStatement st = c.prepareStatement("SELECT n, hash FROM c5_sello ORDER BY n");
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                sellos++;
                revisarSello(rs.getLong(1), rs.getString(2), "tabla c5_sello", hashPorN, hallazgos);
            }
        }
        if (Files.exists(archivoSellos)) {
            for (String linea : Files.readAllLines(archivoSellos, StandardCharsets.UTF_8)) {
                String[] p = linea.trim().split("\\s+");
                if (p.length < 2 || !p[0].matches("\\d+")) continue;
                sellos++;
                revisarSello(Long.parseLong(p[0]), p[1], "archivo " + archivoSellos.getFileName(), hashPorN, hallazgos);
            }
        }
        return new Informe(cadena.size(), filas, sellos, hallazgos);
    }

    private static void revisarSello(long n, String hash, String donde, Map<Long, String> hashPorN,
                                     List<Hallazgo> hallazgos) {
        String actual = hashPorN.get(n);
        if (actual == null) {
            hallazgos.add(new Hallazgo("sello_sin_eslabon", "c5_cadena", String.valueOf(n),
                    "el sello " + n + " (" + donde + ") apunta a un eslabón que ya no existe"));
        } else if (!actual.equals(hash)) {
            hallazgos.add(new Hallazgo("sello_no_coincide", "c5_cadena", String.valueOf(n),
                    "el eslabón " + n + " no coincide con el sello guardado en " + donde
                    + ": la cadena se rehízo"));
        }
    }

    private static List<Eslabon> cadena(Connection c) throws SQLException {
        List<Eslabon> lista = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement(
                "SELECT n, tabla, ref, contenido_sha256, hash_anterior, hash FROM c5_cadena ORDER BY n");
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                lista.add(new Eslabon(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6)));
            }
        }
        return lista;
    }

    /** tabla -> columnas llave, en el orden de c5_custodiada (la misma lista que usan los triggers). */
    private static Map<String, List<String>> custodiadas(Connection c) throws SQLException {
        Map<String, List<String>> m = new LinkedHashMap<>();
        try (PreparedStatement st = c.prepareStatement("SELECT tabla, claves FROM c5_custodiada ORDER BY orden");
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                Array claves = rs.getArray(2);
                m.put(rs.getString(1), List.of((String[]) claves.getArray()));
            }
        }
        return m;
    }

    /** La misma llave y el mismo contenido que calcula el trigger c5_encadenar. */
    private static String consultaFilas(String tabla, List<String> claves) {
        if (!tabla.matches("[a-z0-9_]+")) throw new IllegalArgumentException("tabla inválida: " + tabla);
        StringBuilder ref = new StringBuilder("concat_ws('|'");
        for (String k : claves) {
            if (!k.matches("[a-z0-9_]+")) throw new IllegalArgumentException("llave inválida: " + k);
            ref.append(", to_jsonb(x) ->> '").append(k).append("'");
        }
        ref.append(")");
        return "SELECT " + ref + ", row_to_json(x)::text FROM " + tabla + " x";
    }
}
