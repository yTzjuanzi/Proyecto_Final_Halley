package halley.c4;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Una pregunta de un investigador, por ejemplo
 * {"tipo":"quien_pudo_estar","modulo":"ALM","desde":"01:50","hasta":"02:00"}.
 *
 * Es un valor inmutable. Java no interpreta la pregunta (eso es de Prolog, C2):
 * solo la normaliza para saber cuándo dos preguntas son LA MISMA.
 * Dos preguntas son iguales si tienen el mismo tipo y los mismos campos,
 * sin importar el orden en que se escribieron ni los espacios.
 */
public record Pregunta(String tipo, Map<String, Object> campos) {

    /** Los campos que espera C2 para cada tipo de pregunta (forma/2 en PROLOG/main.pl). */
    public static final Map<String, List<String>> FORMAS = new LinkedHashMap<>();
    static {
        FORMAS.put("donde_pudo_estar", List.of("persona", "hora"));
        FORMAS.put("quien_pudo_estar", List.of("modulo", "desde", "hasta"));
        FORMAS.put("recorrido_posible", List.of("desde", "hasta", "minutos"));
        FORMAS.put("recorrido_sin_registro", List.of("desde", "hasta", "minutos", "hora"));
        FORMAS.put("quien_pudo_usar", List.of("tarjeta", "hora"));
    }

    public Pregunta {
        if (tipo == null || tipo.isBlank()) throw new IllegalArgumentException("la pregunta no tiene \"tipo\"");
        tipo = tipo.trim();
        Map<String, Object> ordenados = new TreeMap<>();
        campos.forEach((k, v) -> ordenados.put(k, v instanceof String s ? s.trim() : v));
        campos = java.util.Collections.unmodifiableMap(ordenados);
    }

    public static Pregunta desdeJson(Map<String, Object> m) {
        if (m == null) throw new IllegalArgumentException("falta la pregunta");
        Map<String, Object> campos = new LinkedHashMap<>(m);
        Object tipo = campos.remove("tipo");
        return new Pregunta(tipo == null ? null : tipo.toString(), campos);
    }

    /** "quien_pudo_estar ALM 01:50 02:00" escrito en consola -> Pregunta. Los números quedan como números. */
    public static Pregunta posicional(String tipo, String... datos) {
        List<String> nombres = FORMAS.get(tipo);
        if (nombres == null) throw new IllegalArgumentException("tipo desconocido. Tipos: " + FORMAS.keySet());
        if (datos.length != nombres.size()) {
            throw new IllegalArgumentException(tipo + " necesita: " + String.join(" ", nombres));
        }
        Map<String, Object> campos = new LinkedHashMap<>();
        for (int i = 0; i < nombres.size(); i++) {
            String v = datos[i];
            campos.put(nombres.get(i), v.matches("\\d+") ? (Object) Long.parseLong(v) : v);
        }
        return new Pregunta(tipo, campos);
    }

    /** Lo que se envía a Prolog: {"tipo": ..., campos...}. */
    public Map<String, Object> aJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tipo", tipo);
        m.putAll(campos);
        return m;
    }

    /** Identifica la pregunta: misma clave = misma pregunta. */
    public String clave() {
        return Json.escribir(aJson());
    }

    /** quien_pudo_estar(desde=01:50, hasta=02:00, modulo=ALM) */
    @Override
    public String toString() {
        StringBuilder b = new StringBuilder(tipo).append('(');
        boolean primero = true;
        for (var e : campos.entrySet()) {
            if (!primero) b.append(", ");
            primero = false;
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        return b.append(')').toString();
    }
}
