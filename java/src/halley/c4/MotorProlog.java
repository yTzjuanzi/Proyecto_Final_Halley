package halley.c4;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * El motor lógico de C2 visto desde Java.
 *
 * C2 carga la evidencia una sola vez al iniciar y no agrega hechos después (no
 * usa assert ni retract). Por eso hay un GRUPO de procesos de Prolog por cada
 * instantánea (por huella). Dentro de un grupo, cada proceso atiende una
 * pregunta a la vez; si todos están ocupados se lanza otro (hasta 4). Así, una
 * pregunta lenta no hace esperar a los demás investigadores.
 *
 * Se guardan los grupos de las últimas 4 instantáneas (original y corregida):
 * una pregunta que llegó justo antes de un cambio de versión todavía termina
 * con la suya.
 */
public final class MotorProlog implements Motor {

    private static final int INSTANTANEAS_MAXIMAS = 4;     // original y corregida
    private static final int PROCESOS_POR_INSTANTANEA = 4;
    private static final Duration LIMITE = Duration.ofSeconds(20);   // C2 se limita a 10 s

    private final Config config;

    // Orden de acceso: el primero es el menos usado recientemente.
    private final LinkedHashMap<String, Grupo> grupos = new LinkedHashMap<>(8, 0.75f, true);

    public MotorProlog(Config config) {
        this.config = config;
    }

    @Override
    public Respuesta responder(Pregunta pregunta, Instantanea evidencia) throws Exception {
        return Respuesta.desdeLinea(grupo(evidencia).preguntar(Json.escribir(pregunta.aJson())));
    }

    /** Lanza Prolog y espera a que cargue la evidencia, con una pregunta vacía. */
    @Override
    public void preparar(Instantanea evidencia) throws Exception {
        grupo(evidencia).preguntar("{\"tipo\":\"preparar\"}");
    }

    private Grupo grupo(Instantanea evidencia) {
        Grupo g;
        Grupo sobrante = null;
        synchronized (grupos) {
            g = grupos.get(evidencia.huella());
            if (g == null) {
                g = new Grupo(evidencia);
                grupos.put(evidencia.huella(), g);
                if (grupos.size() > INSTANTANEAS_MAXIMAS) {
                    Map.Entry<String, Grupo> viejo = grupos.entrySet().iterator().next();
                    grupos.remove(viejo.getKey());
                    sobrante = viejo.getValue();
                }
            }
        }
        // Se cierra fuera del bloqueo: cada proceso termina la pregunta que esté atendiendo.
        if (sobrante != null) sobrante.close();
        return g;
    }

    @Override
    public void close() {
        synchronized (grupos) {
            grupos.values().forEach(Grupo::close);
            grupos.clear();
        }
    }

    /** Los procesos de Prolog cargados con una misma instantánea. */
    private final class Grupo implements AutoCloseable {
        private final Instantanea evidencia;
        private final List<ProcesoProlog> libres = new ArrayList<>();
        private final List<ProcesoProlog> todos = new ArrayList<>();
        private final ReentrantLock candado = new ReentrantLock();
        private final Condition hayLibre = candado.newCondition();

        Grupo(Instantanea evidencia) {
            this.evidencia = evidencia;
        }

        String preguntar(String linea) throws Exception {
            ProcesoProlog p = tomar();
            try {
                return p.preguntar(linea, LIMITE);
            } finally {
                devolver(p);
            }
        }

        private ProcesoProlog tomar() throws InterruptedException {
            candado.lock();
            try {
                while (true) {
                    if (!libres.isEmpty()) return libres.remove(libres.size() - 1);
                    if (todos.size() < PROCESOS_POR_INSTANTANEA) {
                        ProcesoProlog p = new ProcesoProlog(config, evidencia.archivo(),
                                evidencia.huella().substring(0, 8) + "-" + (todos.size() + 1));
                        todos.add(p);
                        return p;
                    }
                    hayLibre.await();   // a lo sumo LIMITE: cada proceso responde o se descarta antes
                }
            } finally {
                candado.unlock();
            }
        }

        private void devolver(ProcesoProlog p) {
            candado.lock();
            try {
                libres.add(p);
                hayLibre.signal();
            } finally {
                candado.unlock();
            }
        }

        @Override
        public void close() {
            List<ProcesoProlog> copia;
            candado.lock();
            try {
                copia = List.copyOf(todos);
            } finally {
                candado.unlock();
            }
            copia.forEach(ProcesoProlog::close);
        }
    }
}
