package halley.c4;

/**
 * Hilo que mira si C3 incorporó evidencia nueva.
 *
 * Cada segundo pregunta la última versión de resultado_vivo. Si creció:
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
        Instantanea actual = consultas.vigente();
        long ultima = fuente.ultimaVersion();
        if (ultima > actual.version()) {
            Instantanea nueva = fuente.construir(ultima);
            if (nueva.mismaEvidenciaQue(actual)) {
                // Llegaron lecturas, pero ninguna se usó (descartadas o duplicadas).
                consultas.publicar(actual.conVersion(ultima));
            } else {
                motor.preparar(nueva);
                consultas.publicar(nueva);
                System.out.printf("[c4] evidencia nueva: versión %d, %d eventos en vivo, huella %s%n",
                        nueva.version(), nueva.eventosVivos(), nueva.huella().substring(0, 12));
            }
        }
        // Siempre: así se reintentan las suscripciones que fallaron en una vuelta anterior.
        avisos.revisarTodas(consultas.vigente());
    }
}
