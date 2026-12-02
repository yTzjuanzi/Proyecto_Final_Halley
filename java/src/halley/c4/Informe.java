package halley.c4;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Pide el informe del caso a C6 (programa en Haskell) cuando un investigador lo
 * solicita. C4 no arma el informe: solo lanza a C6 con el nombre de quien lo pide
 * y le devuelve al investigador dónde quedó.
 */
final class Informe {

    record Resultado(String archivo, List<Object> salida) {}

    private static final long LIMITE_S = 90;

    private Informe() {}

    static Resultado generar(Config config, String investigador) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(config.informe(), "--solicita", investigador);
        pb.redirectErrorStream(true);
        Process p;
        try {
            p = pb.start();
        } catch (IOException e) {
            throw new IOException("No se pudo ejecutar el informe (C6): '" + config.informe()
                    + "'. Compile informe-haskell o configure HALLEY_INFORME.", e);
        }
        p.getOutputStream().close();
        List<Object> lineas = new ArrayList<>();
        String archivo = null;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String l;
            while ((l = r.readLine()) != null) {
                lineas.add(l);
                if (l.startsWith("Informe del caso escrito en: ")) archivo = l.substring(29).trim();
            }
        }
        if (!p.waitFor(LIMITE_S, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IOException("el informe tardó más de " + LIMITE_S + " s");
        }
        if (p.exitValue() != 0 || archivo == null) {
            throw new IOException("el informe (C6) falló: " + String.join(" | ", lineas.stream().map(String::valueOf).toList()));
        }
        return new Resultado(archivo, lineas);
    }
}
