package halley.c4;

/**
 * Hilo que mira si C3 incorporó evidencia nueva.
 *
 * Cada segundo pregunta la última versión de resultado_vivo y la última
 * corrección de C5. Para cada modo (original y corregida), si algo creció:
 *   1. arma la instantánea nueva (inmutable) y prepara Prolog con ella;
 *   2. solo cuando está lista, la publica (las preguntas nuevas la usan);
 *   3. revisa las suscripciones y envía las alertas.
 *
 * Si la base o Prolog fallan, C4 sigue respondiendo con la instantánea que ya
 * tiene y el vigilante vuelve a intentar en la siguiente vuelta.
 */
public final class Vigilante implements Runnable {

    private static final long PAUSA_MS = 1000;

    private final FuenteEvidencia fuente;
    private final Motor motor;
    private final Consultas consultas;
    private final Avisos avisos;
    private boolean fallando;

    public Vigilante(FuenteEvidencia fuente, Motor motor, Consultas consultas, Avisos avisos) {
        this.fuente = fuente;
        this.motor = motor;
        this.consultas = consultas;
        this.avisos = avisos;
    }

    @Override
    public void run() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                revisarUnaVez();
                if (fallando) System.out.println("[c4] vigilante recuperado");
                fallando = false;
            } catch (Exception e) {
                if (!fallando) System.err.println("[c4] vigilante: " + e.getMessage() + " (se reintenta)");
                fallando = true;
            }
            try {
                Thread.sleep(PAUSA_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    void revisarUnaVez() throws Exception {
        long version = fuente.ultimaVersion();
        long correccion = fuente.ultimaCorreccion();
        actualizar(Modo.ORIGINAL, version, 0);
        actualizar(Modo.CORREGIDA, version, correccion);
        // Siempre: así se reintentan las suscripciones que fallaron en una vuelta anterior.
        avisos.revisarTodas(consultas.vigente(Modo.ORIGINAL));
    }

    /** Arma y publica la instantánea de un modo si llegó evidencia o una corrección nueva. */
    private void actualizar(Modo modo, long version, long correccion) throws Exception {
        Instantanea actual = consultas.vigente(modo);
        if (version <= actual.version() && correccion <= actual.correcciones()) return;
        Instantanea nueva = fuente.construir(version, modo, correccion);
        if (nueva.mismaEvidenciaQue(actual)) {
            // Llegaron lecturas o correcciones, pero no cambiaron nada (descartadas, duplicadas...).
            consultas.publicar(actual.conVersion(version, nueva.correcciones()));
            return;
        }
        motor.preparar(nueva);
        consultas.publicar(nueva);
        System.out.printf("[c4] evidencia %s nueva: %s, %d eventos en vivo, huella %s%n",
                modo.texto(), nueva.descripcion(), nueva.eventosVivos(), nueva.huella().substring(0, 12));
    }
}
