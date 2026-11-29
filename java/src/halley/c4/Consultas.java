package halley.c4;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Responde preguntas de varios investigadores a la vez, de forma CONSISTENTE.
 *
 * 1. Hay una sola instantánea vigente. Se reemplaza de un golpe (AtomicReference)
 *    cuando ya está lista, nunca a medias.
 * 2. Cada pregunta toma la instantánea vigente al llegar y se responde contra ella.
 * 3. Las respuestas se guardan por (huella de la evidencia, pregunta). Si dos
 *    investigadores hacen la misma pregunta al mismo tiempo, el segundo espera
 *    el MISMO cálculo que el primero (computeIfAbsent): Prolog responde una sola
 *    vez y ambos reciben exactamente el mismo texto.
 */
public final class Consultas implements AutoCloseable {

    /** Una respuesta junto con la evidencia contra la que se calculó. */
    public record Resultado(Pregunta pregunta, Instantanea evidencia, Respuesta respuesta) {}

    private static final long ESPERA_MAXIMA_S = 25;
    private static final int HUELLAS_EN_MEMORIA = 5;

    private final Motor motor;
    private final AtomicReference<Instantanea> vigente;
    private final Map<String, CompletableFuture<Respuesta>> respuestas = new ConcurrentHashMap<>();
    private final Deque<String> huellasRecientes = new ArrayDeque<>();
    private final ExecutorService hilos = Executors.newVirtualThreadPerTaskExecutor();

    public Consultas(Motor motor, Instantanea inicial) {
        this.motor = motor;
        this.vigente = new AtomicReference<>(inicial);
        recordarHuella(inicial.huella());
    }

    public Instantanea vigente() {
        return vigente.get();
    }

    /** Publica una instantánea nueva. Las preguntas que ya empezaron siguen con la suya. */
    public void publicar(Instantanea nueva) {
        vigente.set(nueva);
        recordarHuella(nueva.huella());
    }

    /** Pregunta contra la evidencia vigente en este momento. */
    public Resultado preguntar(Pregunta pregunta) throws Exception {
        Instantanea evidencia = vigente.get();     // se fija UNA vez
        return new Resultado(pregunta, evidencia, responderCon(pregunta, evidencia));
    }

    /** Pregunta contra una instantánea dada (lo usa el vigilante de suscripciones). */
    public Respuesta responderCon(Pregunta pregunta, Instantanea evidencia) throws Exception {
        String clave = evidencia.huella() + "|" + pregunta.clave();
        CompletableFuture<Respuesta> calculo = respuestas.computeIfAbsent(clave,
                k -> CompletableFuture.supplyAsync(() -> calcular(pregunta, evidencia), hilos));
        try {
            return calculo.get(ESPERA_MAXIMA_S, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            respuestas.remove(clave, calculo);        // los errores no se guardan: se reintenta
            Throwable causa = e.getCause() instanceof CompletionException c ? c.getCause() : e.getCause();
            throw causa instanceof Exception ex ? ex : new Exception(causa);
        } catch (TimeoutException e) {
            respuestas.remove(clave, calculo);
            throw new TimeoutException("el motor lógico no respondió a tiempo");
        }
    }

    private Respuesta calcular(Pregunta pregunta, Instantanea evidencia) {
        try {
            return motor.responder(pregunta, evidencia);
        } catch (Exception e) {
            throw new CompletionException(e);
        }
    }

    /** Solo se guardan respuestas de las últimas instantáneas, para no crecer sin límite. */
    private void recordarHuella(String huella) {
        synchronized (huellasRecientes) {
            huellasRecientes.remove(huella);
            huellasRecientes.addLast(huella);
            while (huellasRecientes.size() > HUELLAS_EN_MEMORIA) {
                String vieja = huellasRecientes.removeFirst();
                respuestas.keySet().removeIf(k -> k.startsWith(vieja + "|"));
            }
        }
    }

    @Override
    public void close() {
        hilos.shutdownNow();
        motor.close();
    }
}
