package halley.c4;

import java.util.Map;

/** Por donde le llegan mensajes a un investigador conectado (una Sesion TCP). */
public interface Canal {

    /** Devuelve false si el mensaje no se pudo enviar (conexión cerrada). */
    boolean enviar(Map<String, Object> mensaje);
}
