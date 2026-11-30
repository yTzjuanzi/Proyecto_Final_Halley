package halley.c5;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import halley.c4.Config;
import halley.c4.Json;
import halley.c4.Modo;
import halley.c4.Motor;
import halley.c4.MotorProlog;

/**
 * C5: custodiar la evidencia. Desde la raíz del repositorio:
 *
 *   java -cp "java/out;java/lib/*" halley.c5.Custodio <orden> [opciones]
 *
 *   cargar                       pone bajo custodia los 8 archivos y la integración de C1
 *   sellar                       anota el último hash de la cadena (en la base y en custodia/sellos.txt)
 *   verificar                    demuestra que nada fue alterado (o dice qué y dónde)
 *   corregir --agencia A --fuente F --segundos S --motivo M [--evento ID] [--campo valor ...]
 *                                registra una corrección de reloj, aparte de la evidencia
 *   anular --agencia A --evento ID --motivo M
 *                                registra que una agencia declara inválido un evento
 *   correcciones                 lista las correcciones registradas
 *   reconstruir [id | todas]     rehace respuestas pasadas solo con la base y las compara
 */
public final class Custodio {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("Uso: Custodio cargar | sellar | verificar | corregir ... | anular ... | correcciones | reconstruir [id|todas]");
            return;
        }
        Config config = Config.desdeEntorno();
        Map<String, String> op = opciones(Arrays.copyOfRange(args, 1, args.length));
        try (Connection c = BaseDatos.abrir(config)) {
            int salida = switch (args[0]) {
                case "cargar" -> cargar(c, config);
                case "sellar" -> sellar(c);
                case "verificar" -> verificar(c);
                case "corregir" -> corregir(c, op);
                case "anular" -> anular(c, op);
                case "correcciones" -> listar(c);
                case "reconstruir" -> reconstruir(c, config, args.length > 1 ? args[1] : "todas");
                default -> {
                    System.out.println("Orden desconocida: " + args[0]);
                    yield 2;
                }
            };
            System.exit(salida);
        }
    }

    // --------------------------------------------------------------- cargar

    private static int cargar(Connection c, Config config) throws Exception {
        Path datos = Path.of(Config.entorno("HALLEY_DATOS", "datos")).toAbsolutePath();
        Carga.Resumen r = Carga.cargar(c, datos, config.evidencia());
        System.out.println("Archivos originales nuevos bajo custodia: " + r.archivosNuevos() + " (de " + datos + ")");
        if (r.integracionNueva()) {
            System.out.println("Integración de C1 custodiada:     " + r.integracion());
            System.out.println("  Personas:                       " + r.personas());
            System.out.println("  Líneas originales (registros):  " + r.registros());
            System.out.println("  Eventos:                        " + r.eventos());
            System.out.println("  Problemas:                      " + r.problemas());
        } else {
            System.out.println("Esa integración ya estaba custodiada (integración " + r.integracion() + "): no se duplicó nada.");
        }
        resumenArchivos(c);
        System.out.println("Eslabones en la cadena:           " + numero(c, "SELECT count(*) FROM c5_cadena"));
        return 0;
    }

    private static void resumenArchivos(Connection c) throws Exception {
        try (PreparedStatement st = c.prepareStatement("""
                SELECT f.archivo, a.bytes, a.sha256 FROM c5_archivo a JOIN c5_fuente f ON f.id = a.fuente
                 ORDER BY f.archivo, a.id""");
             ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                System.out.printf("  %-16s %6d bytes  sha256 %s%n", rs.getString(1), rs.getLong(2), rs.getString(3).substring(0, 16));
            }
        }
    }

    // -------------------------------------------------------- sellar/verificar

    private static Path archivoSellos() {
        return Path.of(Config.entorno("HALLEY_SELLOS", "custodia/sellos.txt")).toAbsolutePath();
    }

    private static int sellar(Connection c) throws Exception {
        long n;
        String hash;
        try (PreparedStatement st = c.prepareStatement("SELECT n, hash FROM c5_cadena ORDER BY n DESC LIMIT 1");
             ResultSet rs = st.executeQuery()) {
            if (!rs.next()) {
                System.out.println("La cadena está vacía: no hay nada que sellar.");
                return 1;
            }
            n = rs.getLong(1);
            hash = rs.getString(2);
        }
        try (PreparedStatement st = c.prepareStatement("INSERT INTO c5_sello (n, hash) VALUES (?, ?) ON CONFLICT DO NOTHING")) {
            st.setLong(1, n);
            st.setString(2, hash);
            st.executeUpdate();
        }
        Path archivo = archivoSellos();
        Files.createDirectories(archivo.getParent());
        String linea = n + " " + hash + " " + Instant.now() + System.lineSeparator();
        Files.writeString(archivo, linea, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        System.out.println("Sello: eslabón " + n + ", hash " + hash);
        System.out.println("Anotado en la base (c5_sello) y en " + archivo);
        System.out.println("Envíen una copia de ese archivo a las agencias: así nadie puede rehacer la cadena sin que se note.");
        return 0;
    }

    private static int verificar(Connection c) throws Exception {
        Path archivo = archivoSellos();
        Verificador.Informe inf = Verificador.verificar(c, archivo);
        System.out.println("Eslabones revisados:  " + inf.eslabones());
        System.out.println("Sellos revisados:     " + inf.sellosRevisados()
                + (Files.exists(archivo) ? "" : "  (no existe " + archivo + ": corra 'sellar')"));
        System.out.println("Filas revisadas por tabla:");
        inf.filasPorTabla().forEach((t, n) -> System.out.printf("  %-16s %6d%n", t, n));
        if (inf.integra()) {
            System.out.println("RESULTADO: la evidencia está ÍNTEGRA. Ninguna fila fue cambiada, borrada ni agregada por fuera.");
            return 0;
        }
        System.out.println("RESULTADO: la evidencia fue ALTERADA. Hallazgos:");
        for (Verificador.Hallazgo h : inf.hallazgos()) {
            System.out.printf("  [%s] %s %s: %s%n", h.tipo(), h.tabla(), h.ref(), h.detalle());
        }
        return 1;
    }

    // ----------------------------------------------------------- correcciones

    private static final Set<String> OPCIONES = Set.of("agencia", "fuente", "segundos", "motivo", "evento");

    private static int corregir(Connection c, Map<String, String> op) throws Exception {
        requerir(op, "agencia", "fuente", "segundos", "motivo");
        int segundos = Integer.parseInt(op.get("segundos"));
        Map<String, Object> filtro = new LinkedHashMap<>();
        op.forEach((k, v) -> { if (!OPCIONES.contains(k)) filtro.put(k, v); });
        long id;
        try (PreparedStatement st = c.prepareStatement("""
                INSERT INTO c5_correccion (agencia, tipo, fuente, filtro, evento, segundos, motivo)
                VALUES (?, 'desfase_reloj', ?, ?::jsonb, ?, ?, ?) RETURNING id""")) {
            st.setString(1, op.get("agencia"));
            st.setString(2, op.get("fuente"));
            st.setString(3, Json.escribir(filtro));
            st.setString(4, op.get("evento"));
            st.setInt(5, segundos);
            st.setString(6, op.get("motivo"));
            try (ResultSet rs = st.executeQuery()) {
                rs.next();
                id = rs.getLong(1);
            }
        }
        long registrada = id;
        Correccion corr = Correccion.leer(c, id).stream().filter(k -> k.id() == registrada).findFirst().orElseThrow();
        System.out.println("Corrección registrada: " + corr.resumen());
        afectados(c, op.get("fuente"), filtro, op.get("evento"));
        System.out.println("La evidencia original no se modificó. Para usarla: modo corregida (C4).");
        return 0;
    }

    private static int anular(Connection c, Map<String, String> op) throws Exception {
        requerir(op, "agencia", "evento", "motivo");
        try (PreparedStatement st = c.prepareStatement("""
                INSERT INTO c5_correccion (agencia, tipo, evento, motivo)
                VALUES (?, 'anular_evento', ?, ?) RETURNING id""")) {
            st.setString(1, op.get("agencia"));
            st.setString(2, op.get("evento"));
            st.setString(3, op.get("motivo"));
            try (ResultSet rs = st.executeQuery()) {
                rs.next();
                System.out.println("Corrección registrada: C5-" + rs.getLong(1) + ", se anula " + op.get("evento"));
            }
        }
        afectados(c, null, Map.of(), op.get("evento"));
        System.out.println("La evidencia original no se modificó. Para usarla: modo corregida (C4).");
        return 0;
    }

    /** Muestra qué eventos (de archivo o en vivo) toca la corrección. */
    private static void afectados(Connection c, String fuente, Map<String, Object> filtro, String evento) throws Exception {
        try (PreparedStatement st = c.prepareStatement("""
                SELECT datos->>'id', datos->>'nominal', datos->>'original' FROM (
                    SELECT datos FROM c5_evento WHERE integracion = (SELECT max(id) FROM c5_integracion)
                    UNION ALL
                    SELECT datos FROM evento_vivo) x
                 WHERE (?::text IS NULL OR datos->>'fuente' = ?)
                   AND datos @> ?::jsonb
                   AND (?::text IS NULL OR datos->>'id' = ?)
                 ORDER BY (datos->>'t0')::bigint""")) {
            st.setString(1, fuente);
            st.setString(2, fuente);
            st.setString(3, Json.escribir(filtro));
            st.setString(4, evento);
            st.setString(5, evento);
            try (ResultSet rs = st.executeQuery()) {
                int n = 0;
                while (rs.next()) {
                    if (n++ == 0) System.out.println("Eventos que toca:");
                    System.out.printf("  %-16s %s  %s%n", rs.getString(1), rs.getString(2), rs.getString(3));
                }
                if (n == 0) System.out.println("Aviso: por ahora no toca ningún evento (puede servir para lecturas futuras).");
            }
        }
    }

    private static int listar(Connection c) throws Exception {
        List<Correccion> todas = Correccion.leer(c, Long.MAX_VALUE);
        if (todas.isEmpty()) System.out.println("No hay correcciones registradas.");
        for (Correccion k : todas) {
            System.out.println(k.resumen());
            System.out.println("    Motivo: " + k.motivo());
        }
        return 0;
    }

    // ------------------------------------------------------------- reconstruir

    private static int reconstruir(Connection c, Config config, String cual) throws Exception {
        try (Motor motor = new MotorProlog(config)) {
            Reconstructor r = new Reconstructor(c, config, motor);
            List<Reconstructor.Consulta> consultas = r.consultas(cual.equals("todas") ? null : cual);
            if (consultas.isEmpty()) {
                System.out.println("No hay consultas con ese id.");
                return 1;
            }
            int iguales = 0;
            for (Reconstructor.Consulta q : consultas) {
                Reconstructor.Resultado res = r.reconstruir(q);
                boolean ok = res.mismaEvidencia() && res.mismaRespuesta();
                if (ok) iguales++;
                System.out.printf("%s  %s  %s  evidencia %s versión %d%s%n", q.id().substring(0, 8), q.investigador(),
                        q.pregunta(), q.modo().texto(), q.version(),
                        q.modo() == Modo.CORREGIDA ? " (hasta corrección " + q.correcciones() + ")" : "");
                System.out.println("    misma evidencia (huella " + q.huella().substring(0, 12) + "): " + (res.mismaEvidencia() ? "sí" : "NO"));
                System.out.println("    misma respuesta, texto por texto:        " + (res.mismaRespuesta() ? "sí" : "NO"));
                if (consultas.size() == 1 && ok) System.out.println("    Respuesta: " + res.respuestaNueva());
            }
            System.out.printf("RESULTADO: %d de %d respuestas reconstruidas exactamente desde la base.%n",
                    iguales, consultas.size());
            return iguales == consultas.size() ? 0 : 1;
        }
    }

    // ---------------------------------------------------------------- ayudas

    /** "--agencia X --puerta P4" -> {agencia=X, puerta=P4} */
    static Map<String, String> opciones(String[] args) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].startsWith("--") && i + 1 < args.length) {
                m.put(args[i].substring(2), args[++i]);
            }
        }
        return m;
    }

    private static void requerir(Map<String, String> op, String... nombres) {
        for (String n : nombres) {
            if (op.get(n) == null || op.get(n).isBlank()) throw new IllegalArgumentException("falta --" + n);
        }
    }

    private static long numero(Connection c, String sql) throws Exception {
        try (PreparedStatement st = c.prepareStatement(sql); ResultSet rs = st.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
