package halley.c4;

import java.util.concurrent.locks.ReentrantLock;

/**
 * "Avíseme si cambia la respuesta a esta pregunta." Pertenece a UN investigador:
 * las alertas de esta suscripción solo le llegan a él.
 *
 * Guarda la última respuesta que el investigador conoce, para comparar cuando
 * llega evidencia nueva. Solo la actualiza el vigilante (un hilo).
 */
public final class Suscripcion {

    private final String id;
    private final String investigador;
    private final Pregunta pregunta;
    private volatile long version;           // versión de evidencia de la última respuesta conocida
    private volatile Respuesta ultima;
    final ReentrantLock candado = new ReentrantLock();   // una revisión a la vez

    public Suscripcion(String id, String investigador, Pregunta pregunta, long version, Respuesta ultima) {
        this.id = id;
        this.investigador = investigador;
        this.pregunta = pregunta;
        this.version = version;
        this.ultima = ultima;
    }

    public String id() { return id; }
    public String investigador() { return investigador; }
    public Pregunta pregunta() { return pregunta; }
    public long version() { return version; }
    public Respuesta ultima() { return ultima; }

    void actualizar(long version, Respuesta respuesta) {
        this.version = version;
        this.ultima = respuesta;
    }
}
