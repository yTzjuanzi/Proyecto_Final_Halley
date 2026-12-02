package halley.c4;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Herramientas para probar C4 paso a paso (desde la raíz del repositorio):
 *
 *   java -cp java/out halley.c4.Herramientas instantanea
 *       arma la instantánea de los archivos de C1 y muestra cuántos eventos tiene
 *
 *   java -cp java/out halley.c4.Herramientas preguntar quien_pudo_usar LP-04 01:39:47
 *       pregunta directo a Prolog, sin servidor
 *
 *   java -cp java/out halley.c4.Herramientas simultaneas 2 quien_pudo_estar ALM 01:50 02:00
 *       N investigadores hacen la misma pregunta al mismo tiempo al servidor
 *       y se comprueba que todos reciben la misma respuesta
 */
public final class Herramientas {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("Uso: Herramientas instantanea | preguntar <tipo> <datos...> | simultaneas <N> <tipo> <datos...>");
            return;
        }
        switch (args[0]) {
            case "instantanea" -> instantanea();
            case "preguntar" -> preguntar(Arrays.copyOfRange(args, 1, args.length));
            case "simultaneas" -> simultaneas(Integer.parseInt(args[1]), Arrays.copyOfRange(args, 2, args.length));
            default -> System.out.println("Herramienta desconocida: " + args[0]);
        }
    }

    private static void instantanea() throws Exception {
        Config config = Config.desdeEntorno();
        FuenteArchivo fuente = new FuenteArchivo(config.evidencia(), config.carpetaTrabajo());
        Instantanea i = fuente.soloArchivos();
        System.out.println("Evidencia:   " + config.evidencia());
        System.out.println("Versión:     " + i.version());
        System.out.println("Eventos:     " + i.eventos().size());
        System.out.println("Huella:      " + i.huella());
        System.out.println("Archivo:     " + i.archivo());
        Map<String, Object> primero = i.eventos().get(0);
        Map<String, Object> ultimo = i.eventos().get(i.eventos().size() - 1);
        System.out.println("Primero:     " + primero.get("nominal") + "  " + primero.get("original"));
        System.out.println("Último:      " + ultimo.get("nominal") + "  " + ultimo.get("original"));
        System.out.println("Entre 01:30 y 02:00: " + i.entre(i.horaDelCaso("01:30"), i.horaDelCaso("02:00")).size() + " eventos");
        // Repetir da la misma huella: la instantánea es reproducible.
        System.out.println("Reproducible: " + fuente.soloArchivos().huella().equals(i.huella()));
    }

    private static void preguntar(String[] args) throws Exception {
        Config config = Config.desdeEntorno();
        Pregunta p = Pregunta.posicional(args[0], Arrays.copyOfRange(args, 1, args.length));
        Instantanea i = new FuenteArchivo(config.evidencia(), config.carpetaTrabajo()).soloArchivos();
        try (Motor motor = new MotorProlog(config)) {
            Respuesta r = motor.responder(p, i);
            System.out.println("Pregunta:  " + p);
            System.out.println("Veredicto: " + r.veredicto());
            System.out.println("Respuesta: " + r.texto());
            System.out.println("JSON:      " + r.json());
        }
    }

    private static void simultaneas(int n, String[] args) throws Exception {
        Map<String, Object> pregunta = Pregunta.posicional(args[0], Arrays.copyOfRange(args, 1, args.length)).aJson();
        String host = Config.entorno("HALLEY_C4_HOST", "127.0.0.1");
        int puerto = Integer.parseInt(Config.entorno("HALLEY_C4_PUERTO", "7004"));
        CountDownLatch listos = new CountDownLatch(n);
        CountDownLatch salida = new CountDownLatch(1);
        List<Future<Map<String, Object>>> respuestas = new ArrayList<>();

        try (ExecutorService hilos = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int k = 1; k <= n; k++) {
                String nombre = "prueba-" + k;
                respuestas.add(hilos.submit(() -> {
                    try (Socket s = new Socket(host, puerto)) {
                        BufferedWriter out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
                        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                        out.write(Json.escribir(Json.objeto("op", "hola", "investigador", nombre)) + "\n");
                        out.flush();
                        in.readLine();                       // confirmación del hola
                        listos.countDown();
                        salida.await();                      // todos salen a la vez
                        out.write(Json.escribir(Json.objeto("op", "preguntar", "pregunta", pregunta)) + "\n");
                        out.flush();
                        String l;
                        while ((l = in.readLine()) != null) {
                            Map<String, Object> m = Json.leerObjeto(l);
                            if ("preguntar".equals(m.get("op")) || Boolean.FALSE.equals(m.get("ok"))) return m;
                        }
                        throw new IllegalStateException("el servidor cerró la conexión");
                    }
                }));
            }
            listos.await();
            salida.countDown();

            String primera = null;
            boolean iguales = true;
            for (int k = 0; k < n; k++) {
                Map<String, Object> m = respuestas.get(k).get();
                String texto = Json.escribir(m.get("respuesta"));
                System.out.printf("prueba-%d: versión %s, veredicto %s%n", k + 1, m.get("version"), m.get("veredicto"));
                if (primera == null) primera = m.get("version") + "|" + texto;
                else iguales &= primera.equals(m.get("version") + "|" + texto);
            }
            System.out.println(iguales ? "RESULTADO: las " + n + " respuestas son idénticas"
                                       : "RESULTADO: hay respuestas distintas");
        }
    }
}
