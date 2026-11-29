package halley.c4;

import java.util.Collections;
import java.util.Map;

/**
 * Lo que respondió el motor lógico (C2) a una pregunta, contra una evidencia.
 *
 * json     = la línea exacta que escribió Prolog. Se guarda tal cual: dos
 *            respuestas son iguales si y solo si este texto es igual.
 * campos   = la misma línea ya leída (veredicto, respuesta, detalle,
 *            evidencia, supuestos).
 */
public record Respuesta(String json, Map<String, Object> campos) {

    public static Respuesta desdeLinea(String linea) {
        return new Respuesta(linea, Collections.unmodifiableMap(Json.leerObjeto(linea)));
    }

    public String veredicto() {
        return String.valueOf(campos.get("veredicto"));
    }

    public String texto() {
        return String.valueOf(campos.get("respuesta"));
    }

    /** ¿Cambió algo (veredicto, detalle, evidencia o supuestos)? */
    public boolean distintaDe(Respuesta otra) {
        return otra == null || !json.equals(otra.json);
    }
}
