package halley.c4;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Solo los archivos que integró C1 (salida/evidencia.json). Hay una única
 * versión, la 0. Sirve para trabajar sin base de datos y es la base que
 * extiende FuentePostgres.
 */
public class FuenteArchivo implements FuenteEvidencia {

    protected final Map<String, Object> base;
    protected final Path carpeta;

    public FuenteArchivo(Path evidencia, Path carpeta) throws IOException {
        if (!Files.exists(evidencia)) {
            throw new IOException("No existe " + evidencia + ". Primero corra el integrador de C1.");
        }
        this.base = Json.leerObjeto(Files.readString(evidencia, StandardCharsets.UTF_8));
        this.carpeta = carpeta;
    }

    /** Con la evidencia base ya leída (por ejemplo, desde la base de datos de C5). */
    protected FuenteArchivo(Map<String, Object> base, Path carpeta) {
        this.base = base;
        this.carpeta = carpeta;
    }

    @Override
    public long ultimaVersion() throws Exception {
        return 0;
    }

    /** Sin base de datos no hay correcciones: la corregida es igual a la original. */
    @Override
    public Instantanea construir(long version, Modo modo, long correccionesHasta) throws Exception {
        return Instantanea.crear(0, modo, 0, base, List.of(), List.of(), carpeta);
    }

    /** Versión 0: la evidencia de C1, sin nada en vivo. */
    public Instantanea soloArchivos() throws IOException {
        return Instantanea.crear(0, base, List.of(), carpeta);
    }

    @Override
    public String descripcion() {
        return "solo archivos (sin eventos en vivo)";
    }
}
