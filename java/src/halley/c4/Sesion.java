package halley.c4;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/**
 * La conexión de UN investigador. Cada sesión corre en su propio hilo virtual:
 * si un investigador se demora o se desconecta, los demás no lo notan.
 *
 * Protocolo: una línea JSON por mensaje (UTF-8), igual que C2 y C3.
 *
 *   {"op":"hola","investigador":"ana"}
 *   {"op":"linea_de_tiempo","desde":"01:30","hasta":"02:00"}          (desde/hasta/fuente opcionales)
 *   {"op":"preguntar","pregunta":{"tipo":"quien_pudo_estar","modulo":"ALM","desde":"01:50","hasta":"02:00"},"avisar":true}
 *   {"op":"preguntar","pregunta":{...},"evidencia":"corregida"}          (con las correcciones de C5)
 *   {"op":"suscripciones"}
 *   {"op":"cancelar","suscripcion":"<id>"}
 *   {"op":"estado"}
 *   {"op":"informe"}                     genera el informe del caso (C6, Haskell) y dice dónde quedó
 *
 * Cada petición puede traer "ref"; la respuesta la devuelve igual, porque las
 * peticiones se atienden en paralelo y las alertas ({"tipo":"alerta",...})
 * pueden llegar en cualquier momento.
 */
public final class Sesion implements Canal, Runnable {

    private final Socket socket;
    private final Consultas consultas;
    private final Avisos avisos;
    private final Registro registro;
    private final Config config;
    private BufferedWriter salida;
    private volatile String investigador;
    private boolean recienConectado;
    private final ReentrantLock escribiendo = new ReentrantLock();

    public Sesion(Socket socket, Consultas consultas, Avisos avisos, Registro registro, Config config) {
        this.socket = socket;
        this.config = config;
        this.consultas = consultas;
        this.avisos = avisos;
        this.registro = registro;
    }

    @Override
    public void run() {
        try (socket;
             BufferedReader entrada = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            salida = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            String linea;
            while ((linea = entrada.readLine()) != null) {
                if (linea.isBlank()) continue;
                if (investigador == null) {
                    // Antes del "hola" se atiende en este mismo hilo.
                    enviar(atender(linea));
                    if (recienConectado) {
                        // Después de confirmar el "hola": entrega las alertas pendientes.
                        recienConectado = false;
                        avisos.conectar(investigador, this);
                    }
                } else {
                    // Cada petición en su propio hilo virtual: una pregunta lenta no
                    // detiene la siguiente. El cliente empareja respuestas con "ref".
                    String peticion = linea;
                    Thread.ofVirtual().name("c4-peticion").start(() -> enviar(atender(peticion)));
                }
            }
        } catch (IOException e) {
            // el investigador cerró la conexión
        } finally {
            if (investigador != null) {
                avisos.desconectar(investigador, this);
                System.out.println("[c4] se desconectó " + investigador);
            }
        }
    }

    /** Nunca lanza excepciones: toda petición recibe una respuesta. */
    Map<String, Object> atender(String linea) {
        Object ref = null;
        try {
            Map<String, Object> m = Json.leerObjeto(linea);
            ref = m.get("ref");
            String op = Json.texto(m, "op");
            if (op == null) throw new IllegalArgumentException("falta \"op\"");
            if (investigador == null && !op.equals("hola")) {
                throw new IllegalArgumentException("primero envíe {\"op\":\"hola\",\"investigador\":\"su nombre\"}");
            }
            Map<String, Object> r = switch (op) {
                case "hola" -> hola(m);
                case "linea_de_tiempo" -> lineaDeTiempo(m);
                case "preguntar" -> preguntar(m);
                case "suscripciones" -> suscripciones();
                case "cancelar" -> cancelar(m);
                case "estado" -> estado();
                case "informe" -> informe();
                default -> throw new IllegalArgumentException("operación desconocida: " + op);
            };
            r.put("ok", true);
            r.put("op", op);
            if (ref != null) r.put("ref", ref);
            return r;
        } catch (Exception e) {
            Map<String, Object> r = Json.objeto("ok", false, "error", String.valueOf(e.getMessage()));
            if (ref != null) r.put("ref", ref);
            return r;
        }
    }

    private Map<String, Object> hola(Map<String, Object> m) {
        String nombre = Json.texto(m, "investigador");
        if (nombre == null || nombre.isBlank()) throw new IllegalArgumentException("falta \"investigador\"");
        if (investigador != null) throw new IllegalArgumentException("esta conexión ya es de " + investigador);
        investigador = nombre.trim();
        System.out.println("[c4] se conectó " + investigador);
        recienConectado = true;
        Instantanea v = consultas.vigente();
        return Json.objeto("investigador", investigador, "version", v.version(),
                "huella", v.huella(), "suscripciones", (long) avisos.de(investigador).size());
    }

    private Map<String, Object> lineaDeTiempo(Map<String, Object> m) {
        Instantanea ev = consultas.vigente(Modo.desde(Json.texto(m, "evidencia")));
        long desde = m.get("desde") == null ? Long.MIN_VALUE : ev.horaDelCaso(Json.texto(m, "desde"));
        long hasta = m.get("hasta") == null ? Long.MAX_VALUE : ev.horaDelCaso(Json.texto(m, "hasta"));
        if (desde > hasta) throw new IllegalArgumentException("\"desde\" es posterior a \"hasta\"");
        String fuente = Json.texto(m, "fuente");
        List<Object> eventos = new ArrayList<>();
        for (Map<String, Object> e : ev.entre(desde, hasta)) {
            if (fuente != null && !fuente.equals(e.get("fuente"))) continue;
            eventos.add(Json.objeto(
                    "id", e.get("id"), "fuente", e.get("fuente"), "canal", e.get("canal"),
                    "tipo", e.get("tipo"), "nominal", e.get("nominal"), "precision", e.get("precision"),
                    "original", e.get("original"), "correcciones", e.get("correcciones")));
        }
        return Json.objeto("version", ev.version(), "evidencia", ev.modo().texto(),
                "correcciones", ev.correcciones(), "huella", ev.huella(),
                "cantidad", (long) eventos.size(), "eventos", eventos);
    }

    private Map<String, Object> preguntar(Map<String, Object> m) throws Exception {
        Pregunta p = Pregunta.desdeJson(Json.comoObjeto(m.get("pregunta")));
        Modo modo = Modo.desde(Json.texto(m, "evidencia"));
        boolean avisar = Boolean.TRUE.equals(m.get("avisar"));
        if (avisar && modo == Modo.CORREGIDA) {
            throw new IllegalArgumentException("las alertas solo se ofrecen sobre la evidencia original");
        }
        Consultas.Resultado r = consultas.preguntar(p, modo);
        String idConsulta = UUID.randomUUID().toString();
        registro.consulta(idConsulta, investigador, r);
        Suscripcion s = avisar ? avisos.suscribir(investigador, r, idConsulta) : null;
        return Json.objeto(
                "consulta", idConsulta,
                "pregunta", p.aJson(),
                "evidencia", modo.texto(),
                "correcciones", r.evidencia().correcciones(),
                "version", r.evidencia().version(),
                "huella", r.evidencia().huella(),
                "veredicto", r.respuesta().veredicto(),
                "respuesta", r.respuesta().campos(),
                "suscripcion", s == null ? null : s.id());
    }

    private Map<String, Object> suscripciones() {
        List<Object> lista = new ArrayList<>();
        for (Suscripcion s : avisos.de(investigador)) {
            lista.add(Json.objeto("suscripcion", s.id(), "pregunta", s.pregunta().aJson(),
                    "version", s.version(), "veredicto", s.ultima().veredicto()));
        }
        return Json.objeto("suscripciones", lista);
    }

    private Map<String, Object> cancelar(Map<String, Object> m) {
        String id = Json.texto(m, "suscripcion");
        if (!avisos.cancelar(investigador, id)) throw new IllegalArgumentException("no tiene una suscripción con id " + id);
        return Json.objeto("suscripcion", id);
    }

    private Map<String, Object> estado() {
        Instantanea v = consultas.vigente(Modo.ORIGINAL);
        Instantanea c = consultas.vigente(Modo.CORREGIDA);
        return Json.objeto("version", v.version(), "huella", v.huella(),
                "eventos", (long) v.eventos().size(), "eventos_vivos", (long) v.eventosVivos(),
                "correcciones", c.correcciones(), "huella_corregida", c.huella(),
                "suscripciones_activas", (long) avisos.cantidad());
    }

    /** Le pide a C6 el informe del caso, a nombre de este investigador. */
    private Map<String, Object> informe() throws Exception {
        Informe.Resultado r = Informe.generar(config, investigador);
        return Json.objeto("archivo", r.archivo(), "salida", r.salida());
    }

    /** Respuestas y alertas pasan por aquí: una línea a la vez, aunque escriban dos hilos. */
    @Override
    public boolean enviar(Map<String, Object> mensaje) {
        escribiendo.lock();
        try {
            salida.write(Json.escribir(mensaje));
            salida.newLine();
            salida.flush();
            return true;
        } catch (IOException e) {
            return false;
        } finally {
            escribiendo.unlock();
        }
    }
}
