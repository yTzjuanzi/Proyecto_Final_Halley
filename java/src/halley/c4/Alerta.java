package halley.c4;

import java.time.Instant;
import java.util.Map;

/** La respuesta a una pregunta suscrita cambió porque llegó evidencia nueva. */
public record Alerta(
        String id,
        Suscripcion suscripcion,
        long versionAnterior,
        Respuesta anterior,
        Instantanea evidencia,
        Respuesta nueva,
        Instant creada) {

    public String investigador() {
        return suscripcion.investigador();
    }

    /** El mensaje que recibe el investigador. */
    public Map<String, Object> aJson() {
        return Json.objeto(
                "tipo", "alerta",
                "alerta", id,
                "suscripcion", suscripcion.id(),
                "pregunta", suscripcion.pregunta().aJson(),
                "version_anterior", versionAnterior,
                "version_nueva", evidencia.version(),
                "huella", evidencia.huella(),
                "veredicto_anterior", anterior == null ? null : anterior.veredicto(),
                "veredicto_nuevo", nueva.veredicto(),
                "respuesta", nueva.campos(),
                "creada", creada.toString());
    }
}
