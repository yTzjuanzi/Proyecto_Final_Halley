package halley.c4;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Consola de un investigador. Se pueden abrir varias a la vez, una por investigador:
 *
 *   java -cp java/out halley.c4.Cliente ana
 *
 * Comandos:
 *   tiempo [desde hasta]                     línea de tiempo (por ejemplo: tiempo 01:30 02:00)
 *   preguntar <tipo> <datos...>              por ejemplo: preguntar quien_pudo_estar ALM 01:50 02:00
 *   avisar <tipo> <datos...>                 pregunta y pide alerta si la respuesta cambia
 *   json {"tipo":...}                        pregunta escrita en JSON
 *   modo original | modo corregida           con qué evidencia responder (C5)
 *   informe                                  genera el informe del caso (C6)
 *   suscripciones | cancelar <id> | estado | ayuda | salir
 *
 * Las alertas se imprimen en cuanto llegan, aunque el investigador esté escribiendo.
 */
public final class Cliente {

    private int siguienteRef = 1;
    private String evidencia = "original";     // modo original | modo corregida

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.out.println("Uso: java -cp java/out halley.c4.Cliente <nombre del investigador>");
            return;
        }
        new Cliente().correr(String.join(" ", args));
    }

    private void correr(String nombre) throws IOException {
        String host = Config.entorno("HALLEY_C4_HOST", "127.0.0.1");
        int puerto = Integer.parseInt(Config.entorno("HALLEY_C4_PUERTO", "7004"));
        try (Socket socket = new Socket(host, puerto);
             BufferedReader teclado = new BufferedReader(new InputStreamReader(System.in))) {
            BufferedWriter salida = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader entrada = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

            Thread lector = Thread.ofPlatform().daemon().start(() -> {
                try {
                    String l;
                    while ((l = entrada.readLine()) != null) mostrar(Json.leerObjeto(l));
                    System.out.println("\n[el servidor cerró la conexión]");
                } catch (IOException e) {
                    System.out.println("\n[conexión perdida: " + e.getMessage() + "]");
                }
                System.exit(0);
            });

            enviar(salida, Json.objeto("op", "hola", "investigador", nombre));
            ayuda();
            String linea;
            while ((linea = teclado.readLine()) != null) {
                linea = linea.trim();
                if (linea.isEmpty()) continue;
                if (linea.equals("salir")) break;
                try {
                    Map<String, Object> peticion = comando(linea);
                    if (peticion != null) enviar(salida, peticion);
                } catch (IllegalArgumentException e) {
                    System.out.println("  ! " + e.getMessage());
                }
            }
            lector.interrupt();
        }
    }

    private Map<String, Object> comando(String linea) {
        String[] p = linea.split("\\s+");
        String c = p[0].toLowerCase();
        return switch (c) {
            case "ayuda" -> { ayuda(); yield null; }
            case "modo" -> {
                if (p.length < 2 || !(p[1].equals("original") || p[1].equals("corregida"))) {
                    throw new IllegalArgumentException("uso: modo original | modo corregida");
                }
                evidencia = p[1];
                System.out.println("  Desde ahora las preguntas y la línea de tiempo usan la evidencia " + evidencia + ".");
                System.out.print("> ");
                yield null;
            }
            case "tiempo" -> {
                Map<String, Object> m = Json.objeto("op", "linea_de_tiempo", "evidencia", evidencia);
                if (p.length >= 3) { m.put("desde", p[1]); m.put("hasta", p[2]); }
                yield m;
            }
            case "preguntar", "avisar" -> {
                if (p.length < 2) throw new IllegalArgumentException("falta el tipo de pregunta. Tipos: " + Pregunta.FORMAS.keySet());
                yield Json.objeto("op", "preguntar", "pregunta", Pregunta.posicional(p[1], Arrays.copyOfRange(p, 2, p.length)).aJson(),
                        "avisar", c.equals("avisar"), "evidencia", evidencia);
            }
            case "json" -> Json.objeto("op", "preguntar",
                    "pregunta", Json.leerObjeto(linea.substring(4).trim()), "avisar", false, "evidencia", evidencia);
            case "suscripciones" -> Json.objeto("op", "suscripciones");
            case "estado" -> Json.objeto("op", "estado");
            case "informe" -> {
                System.out.println("  Generando el informe del caso (C6)...");
                yield Json.objeto("op", "informe");
            }
            case "cancelar" -> {
                if (p.length < 2) throw new IllegalArgumentException("uso: cancelar <id de la suscripción>");
                yield Json.objeto("op", "cancelar", "suscripcion", p[1]);
            }
            default -> throw new IllegalArgumentException("comando desconocido (escriba ayuda)");
        };
    }

    private synchronized void enviar(BufferedWriter salida, Map<String, Object> m) throws IOException {
        m.put("ref", siguienteRef++);
        salida.write(Json.escribir(m));
        salida.newLine();
        salida.flush();
    }

    // ------------------------------------------------------------ pantalla

    private static synchronized void mostrar(Map<String, Object> m) {
        if ("alerta".equals(m.get("tipo"))) {
            System.out.printf("%n*** ALERTA (suscripción %s) ***%n", m.get("suscripcion"));
            System.out.printf("  Llegó evidencia nueva: versión %s -> %s%n", m.get("version_anterior"), m.get("version_nueva"));
            System.out.printf("  Pregunta: %s%n", Json.escribir(m.get("pregunta")));
            System.out.printf("  Antes: %s   Ahora: %s%n", m.get("veredicto_anterior"), m.get("veredicto_nuevo"));
            mostrarRespuesta(Json.comoObjeto(m.get("respuesta")));
        } else if (Boolean.FALSE.equals(m.get("ok"))) {
            System.out.println("  ! " + m.get("error"));
        } else {
            switch (String.valueOf(m.get("op"))) {
                case "hola" -> System.out.printf("Conectado como %s. Evidencia versión %s. Suscripciones: %s%n",
                        m.get("investigador"), m.get("version"), m.get("suscripciones"));
                case "preguntar" -> {
                    System.out.printf("%n[evidencia %s, versión %s%s, huella %s]%n", m.get("evidencia"), m.get("version"),
                            "corregida".equals(m.get("evidencia")) ? ", " + m.get("correcciones") + " correcciones" : "",
                            String.valueOf(m.get("huella")).substring(0, 12));
                    mostrarRespuesta(Json.comoObjeto(m.get("respuesta")));
                    if (m.get("suscripcion") != null) {
                        System.out.println("  -> Le aviso si cambia. Suscripción: " + m.get("suscripcion"));
                    }
                }
                case "linea_de_tiempo" -> {
                    System.out.printf("%nLínea de tiempo (evidencia %s, versión %s): %s eventos%n",
                            m.get("evidencia"), m.get("version"), m.get("cantidad"));
                    for (Object o : Json.lista(m, "eventos")) {
                        Map<String, Object> e = Json.comoObjeto(o);
                        String marca = e.get("correcciones") == null ? "" : "  [corregido " + Json.escribir(e.get("correcciones")) + "]";
                        System.out.printf("  %-19s %-11s %-6s %s%s%n", e.get("nominal"), e.get("fuente"),
                                e.get("canal"), String.valueOf(e.get("original")).replace('\n', ' '), marca);
                    }
                }
                case "suscripciones" -> {
                    List<Object> l = Json.lista(m, "suscripciones");
                    if (l.isEmpty()) System.out.println("  (no tiene suscripciones)");
                    for (Object o : l) {
                        Map<String, Object> s = Json.comoObjeto(o);
                        System.out.printf("  %s  %s  (versión %s: %s)%n", s.get("suscripcion"),
                                Json.escribir(s.get("pregunta")), s.get("version"), s.get("veredicto"));
                    }
                }
                case "cancelar" -> System.out.println("  Suscripción cancelada: " + m.get("suscripcion"));
                case "informe" -> {
                    for (Object l : Json.lista(m, "salida")) System.out.println("  " + l);
                    System.out.println("  Ábralo en el navegador: " + m.get("archivo"));
                }
                default -> System.out.println("  " + Json.escribir(m));
            }
        }
        System.out.print("> ");
        System.out.flush();
    }

    private static void mostrarRespuesta(Map<String, Object> r) {
        if (r == null) return;
        System.out.printf("  %s%n  Veredicto: %s%n  %s%n", r.get("pregunta"), r.get("veredicto"), r.get("respuesta"));
        Map<String, Object> detalle = Json.comoObjeto(r.get("detalle"));
        if (detalle != null) {
            detalle.forEach((k, v) -> System.out.printf("  %s: %s%n", k, Json.escribir(v)));
        }
        List<Object> evidencia = Json.lista(r, "evidencia");
        if (!evidencia.isEmpty()) System.out.println("  Evidencia:");
        for (Object o : evidencia) {
            Map<String, Object> e = Json.comoObjeto(o);
            System.out.printf("    %-14s %s%n", e.get("id"), String.valueOf(e.get("original")).replace('\n', ' '));
        }
        for (Object s : Json.lista(r, "supuestos")) System.out.println("    * " + s);
    }

    private static void ayuda() {
        System.out.println("""
                Comandos:
                  tiempo [desde hasta]          ej.: tiempo 01:30 02:00
                  preguntar <tipo> <datos...>   ej.: preguntar quien_pudo_estar ALM 01:50 02:00
                  avisar <tipo> <datos...>      igual, y avisa si la respuesta cambia
                  json {...}                    pregunta escrita en JSON
                  modo original | modo corregida   evidencia con o sin las correcciones (C5)
                  informe                       genera el informe del caso (C6)
                  suscripciones | cancelar <id> | estado | salir
                Tipos: donde_pudo_estar persona hora | quien_pudo_estar modulo desde hasta |
                       recorrido_posible desde hasta minutos | recorrido_sin_registro desde hasta minutos hora |
                       quien_pudo_usar tarjeta hora""");
    }
}
