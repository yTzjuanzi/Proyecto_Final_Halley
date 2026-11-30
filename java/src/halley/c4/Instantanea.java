package halley.c4;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import halley.c5.Correccion;
import halley.c5.Correcciones;

/**
 * La evidencia tal como estaba en un momento: los archivos integrados por C1
 * más los eventos en vivo de C3 hasta cierta versión. Es INMUTABLE.
 *
 * version     = última versión de resultado_vivo incluida (0 = solo archivos)
 * huella      = SHA-256 del archivo escrito; misma huella = misma evidencia
 * archivo     = el JSON que lee Prolog (mismo formato que salida/evidencia.json)
 * eventos     = la línea de tiempo, ordenada por hora
 *
 * modo        = ORIGINAL, o CORREGIDA con las correcciones de C5 hasta "correcciones"
 *
 * Toda pregunta se responde contra UNA instantánea. Así, dos investigadores
 * que preguntan lo mismo con la misma instantánea reciben la misma respuesta,
 * aunque mientras tanto llegue evidencia nueva.
 */
public record Instantanea(
        long version,
        Modo modo,
        long correcciones,
        String huella,
        Path archivo,
        int eventosVivos,
        long medianocheCaso,
        List<Map<String, Object>> eventos) {

    /** Evidencia original: archivos + eventos en vivo hasta "version". */
    public static Instantanea crear(long version,
                                    Map<String, Object> base,
                                    List<Map<String, Object>> vivos,
                                    Path carpeta) throws IOException {
        return crear(version, Modo.ORIGINAL, 0, base, vivos, List.of(), carpeta);
    }

    /**
     * Arma la instantánea y escribe su archivo (si ya existe con esa huella, lo reutiliza).
     * En modo CORREGIDA aplica las correcciones (C5) sobre COPIAS de los eventos.
     */
    public static Instantanea crear(long version, Modo modo, long correccionesHasta,
                                    Map<String, Object> base,
                                    List<Map<String, Object>> vivos,
                                    List<Correccion> correcciones,
                                    Path carpeta) throws IOException {
        // Copia superficial: la evidencia base nunca se modifica.
        Map<String, Object> todo = new LinkedHashMap<>(base);
        List<Object> eventos = new ArrayList<>(Json.lista(base, "eventos"));
        eventos.addAll(vivos);
        if (modo == Modo.CORREGIDA && !correcciones.isEmpty()) {
            Correcciones.Resultado r = Correcciones.aplicar(eventos, correcciones);
            eventos = r.eventos();
            if (!r.anulados().isEmpty()) {
                List<Object> problemas = new ArrayList<>(Json.lista(base, "problemas"));
                problemas.addAll(r.anulados());
                todo.put("problemas", problemas);
            }
        }
        todo.put("eventos", eventos);

        // La huella depende solo del contenido: dos versiones con los mismos eventos
        // (por ejemplo, porque la lectura nueva se descartó) comparten huella.
        String texto = Json.escribir(todo);
        String huella = sha256(texto);

        Files.createDirectories(carpeta);
        Path archivo = carpeta.resolve("evidencia_" + huella.substring(0, 16) + ".json");
        if (!Files.exists(archivo)) {
            // Se escribe en un temporal y se mueve: nadie ve un archivo a medias.
            Path temporal = Files.createTempFile(carpeta, "inst", ".tmp");
            Files.writeString(temporal, texto, StandardCharsets.UTF_8);
            Files.move(temporal, archivo, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }

        List<Map<String, Object>> ordenados = new ArrayList<>();
        for (Object e : eventos) {
            Map<String, Object> m = Json.comoObjeto(e);
            if (m != null) ordenados.add(m);
        }
        ordenados.sort(Comparator.comparingLong(Instantanea::t0)
                .thenComparing(m -> String.valueOf(m.get("id"))));

        long hasta = modo == Modo.CORREGIDA ? correccionesHasta : 0;
        return new Instantanea(version, modo, hasta, huella, archivo, vivos.size(),
                medianoche(Json.texto(base, "fecha_caso")), List.copyOf(ordenados));
    }

    /** La misma evidencia con un número de versión posterior (llegó algo que no se usó). */
    public Instantanea conVersion(long nueva) {
        return conVersion(nueva, correcciones);
    }

    /** La misma evidencia con otra versión o más correcciones que no cambiaron nada. */
    public Instantanea conVersion(long nueva, long correccionesHasta) {
        return new Instantanea(nueva, modo, correccionesHasta, huella, archivo, eventosVivos, medianocheCaso, eventos);
    }

    /** "versión 372" o "versión 372, corregida hasta la corrección 2". */
    public String descripcion() {
        return modo == Modo.ORIGINAL ? "versión " + version
                                     : "versión " + version + ", corregida hasta la corrección " + correcciones;
    }

    public boolean mismaEvidenciaQue(Instantanea otra) {
        return otra != null && huella.equals(otra.huella);
    }

    /** Eventos cuyo intervalo [t0, t1] toca [desde, hasta]. */
    public List<Map<String, Object>> entre(long desde, long hasta) {
        return eventos.stream()
                .filter(e -> t1(e) >= desde && t0(e) <= hasta)
                .toList();
    }

    /** "01:30" o "01:30:15" -> segundos epoch del día del caso. */
    public long horaDelCaso(String hora) {
        String[] p = hora.trim().split(":");
        if (p.length < 2 || p.length > 3) throw new IllegalArgumentException("hora inválida: " + hora + " (use HH:MM)");
        long h = Long.parseLong(p[0]), m = Long.parseLong(p[1]), s = p.length == 3 ? Long.parseLong(p[2]) : 0;
        if (h > 23 || m > 59 || s > 59) throw new IllegalArgumentException("hora inválida: " + hora);
        return medianocheCaso + h * 3600 + m * 60 + s;
    }

    static long t0(Map<String, Object> e) {
        return e.get("t0") instanceof Number n ? n.longValue() : 0L;
    }

    static long t1(Map<String, Object> e) {
        return e.get("t1") instanceof Number n ? n.longValue() : t0(e);
    }

    private static long medianoche(String fecha) {
        if (fecha == null) return 0;
        return LocalDate.parse(fecha).atStartOfDay().toEpochSecond(ZoneOffset.UTC);
    }

    static String sha256(String texto) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(texto.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
