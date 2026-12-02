package halley.c4;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * C4: atender a varios investigadores a la vez (Java).
 *
 *   java -cp "java/out;java/lib/*" halley.c4.Servidor        (desde la raíz del repositorio)
 *
 * Arma la evidencia vigente, lanza el vigilante de evidencia nueva y abre el
 * puerto TCP (7004 por defecto). Cada investigador conectado es una Sesion en
 * su propio hilo virtual.
 */
public final class Servidor {

    public static void main(String[] args) throws Exception {
        Config config = Config.desdeEntorno();

        FuenteEvidencia fuente = config.usarBase() ? new FuentePostgres(config)
                                                   : new FuenteArchivo(config.evidencia(), config.carpetaTrabajo());
        Registro registro = config.usarBase() ? new RegistroPostgres(config) : new Registro.Nulo();
        arrancar(config, fuente, registro, new MotorProlog(config));
    }

    /** Separado de main para poder probarlo con otras fuentes o motores. */
    public static void arrancar(Config config, FuenteEvidencia fuente, Registro registro, Motor motor) throws Exception {

        Instantanea inicial = instantaneaInicial(fuente, Modo.ORIGINAL);
        Instantanea corregida = instantaneaInicial(fuente, Modo.CORREGIDA);
        System.out.printf("[c4] evidencia: %s%n", fuente.descripcion());
        System.out.printf("[c4] versión %d, %d eventos (%d en vivo), huella %s%n", inicial.version(),
                inicial.eventos().size(), inicial.eventosVivos(), inicial.huella().substring(0, 12));
        System.out.printf("[c4] corregida: %d correcciones, huella %s%n",
                corregida.correcciones(), corregida.huella().substring(0, 12));
        try {
            motor.preparar(inicial);   // si Prolog falla, se sabe ya y no en la primera pregunta
        } catch (Exception e) {
            System.err.println("[c4] AVISO: el motor lógico no arrancó: " + e.getMessage());
            System.err.println("[c4] La línea de tiempo funciona; las preguntas reintentan lanzar Prolog.");
        }

        Consultas consultas = new Consultas(motor, inicial, corregida);
        Avisos avisos = new Avisos(consultas, registro);
        try {
            avisos.restaurar();
            System.out.printf("[c4] suscripciones recuperadas: %d%n", avisos.cantidad());
        } catch (Exception e) {
            System.err.println("[c4] no se pudieron recuperar las suscripciones: " + e.getMessage());
        }

        Thread.ofPlatform().daemon().name("c4-vigilante").start(new Vigilante(fuente, motor, consultas, avisos));

        try (ServerSocket servidor = new ServerSocket(config.puerto(), 50, InetAddress.getByName(config.ip()))) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                registro.close();
                consultas.close();
            }));
            System.out.printf("[c4] escuchando investigadores en %s:%d%n", config.ip(), config.puerto());
            while (true) {
                Socket s = servidor.accept();
                Thread.ofVirtual().name("c4-sesion").start(new Sesion(s, consultas, avisos, registro, config));
            }
        }
    }

    /** Si la base no responde al arrancar, se empieza solo con los archivos (versión 0). */
    private static Instantanea instantaneaInicial(FuenteEvidencia fuente, Modo modo) throws Exception {
        try {
            long correcciones = modo == Modo.CORREGIDA ? fuente.ultimaCorreccion() : 0;
            return fuente.construir(fuente.ultimaVersion(), modo, correcciones);
        } catch (java.sql.SQLException e) {
            System.err.println("[c4] la base no responde (" + e.getMessage()
                    + "). Se empieza con los archivos; el vigilante reintenta.");
            if (fuente instanceof FuenteArchivo archivos) return archivos.construir(0, modo, 0);
            throw e;
        }
    }
}
