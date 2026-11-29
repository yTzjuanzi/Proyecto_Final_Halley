package halley.c4;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Suscripciones y alertas.
 *
 * Un investigador pide "avíseme" sobre una pregunta que ya hizo. Cuando llega
 * evidencia nueva, se vuelve a responder esa pregunta con la instantánea nueva;
 * si la respuesta cambió, se crea una alerta y se le envía SOLO a ese
 * investigador (a todas sus conexiones abiertas). Si no está conectado, la
 * alerta queda pendiente y se le entrega cuando vuelva.
 *
 * "Evidencia que afecta a una pregunta" = evidencia que cambia su respuesta
 * (veredicto, detalle, evidencia citada o supuestos).
 */
public final class Avisos {

    private record Pendiente(String idAlerta, Map<String, Object> mensaje) {}

    private final Consultas consultas;
    private final Registro registro;
    private final Map<String, Suscripcion> activas = new ConcurrentHashMap<>();
    private final Map<String, Set<Canal>> conectados = new ConcurrentHashMap<>();
    private final Map<String, Deque<Pendiente>> pendientes = new ConcurrentHashMap<>();
    private final Map<String, ReentrantLock> candados = new ConcurrentHashMap<>();

    public Avisos(Consultas consultas, Registro registro) {
        this.consultas = consultas;
        this.registro = registro;
    }

    /** Al arrancar: recupera de la base las suscripciones activas y las alertas sin entregar. */
    public void restaurar() throws Exception {
        for (Registro.SuscripcionGuardada g : registro.suscripcionesActivas()) {
            activas.put(g.id(), new Suscripcion(g.id(), g.investigador(), g.pregunta(), g.version(),
                    Respuesta.desdeLinea(g.respuesta())));
        }
        for (Registro.AlertaGuardada g : registro.alertasPendientes()) {
            pendientesDe(g.investigador()).add(new Pendiente(g.id(), Json.leerObjeto(g.mensaje())));
        }
    }

    // --------------------------------------------------------- suscripciones

    public Suscripcion suscribir(String investigador, Consultas.Resultado r, String idConsulta) {
        String clave = r.pregunta().clave();
        for (Suscripcion s : activas.values()) {
            if (s.investigador().equals(investigador) && s.pregunta().clave().equals(clave)) return s;
        }
        Suscripcion s = new Suscripcion(UUID.randomUUID().toString(), investigador, r.pregunta(),
                r.evidencia().version(), r.respuesta());
        activas.put(s.id(), s);
        registro.suscripcion(s, idConsulta);

        // Si la evidencia cambió mientras se calculaba la respuesta, se revisa ya.
        Instantanea vigente = consultas.vigente();
        if (vigente.version() > s.version()) revisar(s, vigente);
        return s;
    }

    public boolean cancelar(String investigador, String id) {
        Suscripcion s = activas.get(id);
        if (s == null || !s.investigador().equals(investigador)) return false;
        activas.remove(id);
        registro.cancelacion(id);
        return true;
    }

    public List<Suscripcion> de(String investigador) {
        return activas.values().stream().filter(s -> s.investigador().equals(investigador)).toList();
    }

    public int cantidad() {
        return activas.size();
    }

    // ------------------------------------------------------------- revisión

    /** Revisa todas las suscripciones contra una instantánea (lo llama el vigilante). */
    public void revisarTodas(Instantanea evidencia) {
        for (Suscripcion s : activas.values()) {
            if (evidencia.version() > s.version()) revisar(s, evidencia);
        }
    }

    private void revisar(Suscripcion s, Instantanea evidencia) {
        s.candado.lock();
        try {
            if (evidencia.version() <= s.version() || !activas.containsKey(s.id())) return;
            Respuesta nueva;
            try {
                nueva = consultas.responderCon(s.pregunta(), evidencia);
            } catch (Exception e) {
                // Se queda con la versión anterior: el vigilante lo vuelve a intentar.
                System.err.println("[c4] no se pudo revisar la suscripción " + s.id() + ": " + e.getMessage());
                return;
            }
            if (nueva.distintaDe(s.ultima())) {
                Alerta a = new Alerta(UUID.randomUUID().toString(), s, s.version(), s.ultima(),
                        evidencia, nueva, Instant.now());
                registro.alerta(a);
                entregar(a.investigador(), a.id(), a.aJson());
            }
            s.actualizar(evidencia.version(), nueva);
        } finally {
            s.candado.unlock();
        }
    }

    // ------------------------------------------------------------- entrega

    public void conectar(String investigador, Canal canal) {
        ReentrantLock c = candado(investigador);
        c.lock();
        try {
            conectados.computeIfAbsent(investigador, k -> new CopyOnWriteArraySet<>()).add(canal);
            Deque<Pendiente> cola = pendientesDe(investigador);
            while (!cola.isEmpty()) {
                Pendiente p = cola.peekFirst();
                if (!canal.enviar(p.mensaje())) break;
                cola.removeFirst();
                registro.entrega(p.idAlerta(), investigador);
            }
        } finally {
            c.unlock();
        }
    }

    public void desconectar(String investigador, Canal canal) {
        Set<Canal> canales = conectados.get(investigador);
        if (canales != null) canales.remove(canal);
    }

    private void entregar(String investigador, String idAlerta, Map<String, Object> mensaje) {
        ReentrantLock candado = candado(investigador);
        candado.lock();
        try {
            boolean enviada = false;
            for (Canal c : conectados.getOrDefault(investigador, Set.of())) {
                enviada |= c.enviar(mensaje);
            }
            if (enviada) registro.entrega(idAlerta, investigador);
            else pendientesDe(investigador).add(new Pendiente(idAlerta, mensaje));
        } finally {
            candado.unlock();
        }
    }

    private Deque<Pendiente> pendientesDe(String investigador) {
        return pendientes.computeIfAbsent(investigador, k -> new ArrayDeque<>());
    }

    private ReentrantLock candado(String investigador) {
        return candados.computeIfAbsent(investigador, k -> new ReentrantLock());
    }
}
