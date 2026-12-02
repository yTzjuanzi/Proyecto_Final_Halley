package halley.c4;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Un proceso de SWI-Prolog en modo servicio (C2), cargado con UNA instantánea:
 *
 *     swipl PROLOG/main.pl --servicio --evidencia=<archivo>
 *
 * Protocolo de C2: una pregunta JSON por línea en stdin, una respuesta JSON por
 * línea en stdout. Como es un solo canal, se atiende una pregunta a la vez.
 *
 * Se usa ReentrantLock y no synchronized: con hilos virtuales (Java 21), esperar
 * dentro de un bloque synchronized "clava" el hilo real y puede trabar a todos.
 *
 * Si Prolog no contesta dentro del límite o se cae, el proceso se descarta y
 * se vuelve a lanzar en la siguiente pregunta: una consulta nunca cuelga a C4.
 */
final class ProcesoProlog implements AutoCloseable {

    private static final String FIN = "\u0000fin";

    private final List<String> comando;
    private final String etiqueta;
    private Process proceso;
    private BufferedWriter entrada;
    private BlockingQueue<String> salida;
    private final Deque<String> ultimosErrores = new ArrayDeque<>();
    private boolean retirado;   // ya no está en MotorProlog: no debe quedar vivo
    private final ReentrantLock candado = new ReentrantLock();

    ProcesoProlog(Config config, Path evidencia, String etiqueta) {
        this.comando = List.of(config.swipl(), config.prologMain().toString(), "--servicio",
                "--evidencia=" + evidencia.toAbsolutePath().toString().replace('\\', '/'));
        this.etiqueta = etiqueta;
    }

    String preguntar(String lineaJson, Duration limite) throws IOException, TimeoutException {
        candado.lock();
        try {
            iniciarSiHaceFalta();
            entrada.write(lineaJson);
            entrada.newLine();
            entrada.flush();
            String linea = salida.poll(limite.toMillis(), TimeUnit.MILLISECONDS);
            if (linea == null) {
                detener();
                throw new TimeoutException("Prolog no respondió en " + limite.toSeconds() + " s");
            }
            if (linea.equals(FIN)) {
                detener();
                throw new IOException("Prolog terminó inesperadamente. " + errores());
            }
            return linea;
        } catch (IOException e) {
            detener();
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            detener();
            throw new IOException("consulta interrumpida", e);
        } finally {
            if (retirado) detener();
            candado.unlock();
        }
    }

    private void iniciarSiHaceFalta() throws IOException {
        if (proceso != null && proceso.isAlive()) return;
        detener();
        ProcessBuilder pb = new ProcessBuilder(comando);
        try {
            proceso = pb.start();
        } catch (IOException e) {
            throw new IOException("No se pudo ejecutar '" + comando.get(0)
                    + "'. ¿Está instalado SWI-Prolog? (variable HALLEY_SWIPL)", e);
        }
        entrada = new BufferedWriter(new OutputStreamWriter(proceso.getOutputStream(), StandardCharsets.UTF_8));
        BlockingQueue<String> cola = new LinkedBlockingQueue<>();
        salida = cola;
        Process p = proceso;
        // Hilos de plataforma: pasan casi todo el tiempo bloqueados leyendo.
        Thread.ofPlatform().daemon().name("prolog-salida-" + etiqueta).start(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String l;
                while ((l = r.readLine()) != null) {
                    if (!l.isBlank()) cola.add(l);
                }
            } catch (IOException ignorada) {
                // el proceso se cerró
            }
            cola.add(FIN);
        });
        // stderr se lee siempre: si nadie lo lee, Prolog se puede bloquear al escribir.
        Thread.ofPlatform().daemon().name("prolog-errores-" + etiqueta).start(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                String l;
                while ((l = r.readLine()) != null) {
                    System.err.println("[prolog " + etiqueta + "] " + l);
                    synchronized (ultimosErrores) {
                        ultimosErrores.addLast(l);
                        if (ultimosErrores.size() > 10) ultimosErrores.removeFirst();
                    }
                }
            } catch (IOException ignorada) {
                // el proceso se cerró
            }
        });
    }

    private String errores() {
        synchronized (ultimosErrores) {
            return ultimosErrores.isEmpty() ? "" : "Últimos errores: " + String.join(" | ", ultimosErrores);
        }
    }

    private void detener() {
        Optional.ofNullable(proceso).ifPresent(Process::destroyForcibly);
        proceso = null;
    }

    @Override
    public void close() {
        candado.lock();
        try {
            retirado = true;
            detener();
        } finally {
            candado.unlock();
        }
    }
}
