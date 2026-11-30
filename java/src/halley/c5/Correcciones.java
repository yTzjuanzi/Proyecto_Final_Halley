package halley.c5;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import halley.c4.Json;

/**
 * Aplica correcciones sobre una línea de tiempo. Función PURA: recibe la lista de
 * eventos y devuelve otra; los eventos originales no se tocan (se copian los que
 * cambian). Se aplican en orden de llegada (id), así el resultado es siempre el mismo.
 *
 * Cada evento corregido conserva su texto "original" y anota en "notas" y
 * "correcciones" qué se le hizo y por qué: la corrección queda a la vista.
 */
public final class Correcciones {

    private Correcciones() {}

    /** eventos = línea de tiempo corregida; anulados = problemas nuevos, uno por evento anulado. */
    public record Resultado(List<Object> eventos, List<Object> anulados) {}

    public static Resultado aplicar(List<Object> eventos, List<Correccion> correcciones) {
        List<Object> salida = new ArrayList<>();
        List<Object> anulados = new ArrayList<>();
        for (Object o : eventos) {
            Map<String, Object> e = Json.comoObjeto(o);
            if (e == null) {
                salida.add(o);
                continue;
            }
            Map<String, Object> actual = e;
            boolean anulado = false;
            for (Correccion c : correcciones) {
                if (!c.afecta(actual)) continue;
                if (c.tipo().equals("anular_evento")) {
                    anulados.add(problema(c, actual));
                    anulado = true;
                    break;
                }
                if (c.tipo().equals("desfase_reloj")) actual = desplazar(actual, c);
            }
            if (!anulado) salida.add(actual);
        }
        return new Resultado(salida, anulados);
    }

    /** Copia del evento con la hora movida c.segundos(). */
    static Map<String, Object> desplazar(Map<String, Object> e, Correccion c) {
        long s = c.segundos();
        Map<String, Object> copia = new LinkedHashMap<>(e);
        for (String campo : List.of("t0", "t1")) {
            if (copia.get(campo) instanceof Number n) copia.put(campo, n.longValue() + s);
        }
        for (String campo : List.of("desde", "hasta", "nominal")) {
            if (copia.get(campo) instanceof String iso) copia.put(campo, moverIso(iso, s));
        }
        anotar(copia, c);
        return copia;
    }

    private static String moverIso(String iso, long segundos) {
        try {
            return Instant.parse(iso).plusSeconds(segundos).toString();
        } catch (DateTimeParseException e) {
            return iso;    // no es una hora: se deja igual
        }
    }

    private static void anotar(Map<String, Object> copia, Correccion c) {
        List<Object> notas = new ArrayList<>(Json.lista(copia, "notas"));
        notas.add("corregido: " + c.resumen() + ". Motivo: " + c.motivo());
        copia.put("notas", notas);
        List<Object> ids = new ArrayList<>(Json.lista(copia, "correcciones"));
        ids.add(c.id());
        copia.put("correcciones", ids);
    }

    /** Un evento anulado no desaparece sin rastro: queda como problema. */
    private static Map<String, Object> problema(Correccion c, Map<String, Object> e) {
        return Json.objeto(
                "id", "COR-" + c.id(),
                "tipo", "anulado_por_correccion",
                "severidad", "descartado",
                "origenes", List.of(),
                "eventos", List.of(String.valueOf(e.get("id"))),
                "descripcion", c.resumen() + ". Motivo: " + c.motivo());
    }
}
