package halley.c4;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON mínimo, sin bibliotecas externas.
 *
 * Objeto -> LinkedHashMap (conserva el orden de las claves)
 * Lista  -> ArrayList
 * Texto  -> String
 * Número -> Long si es entero, BigDecimal si tiene decimales (se conserva tal cual)
 * true/false -> Boolean, null -> null
 *
 * Escribir lo mismo que se leyó da el mismo texto: eso importa para la huella
 * de cada instantánea de evidencia.
 */
public final class Json {

    private Json() {}

    // ------------------------------------------------------------------ leer

    public static Object leer(String texto) {
        Lector l = new Lector(texto);
        l.espacios();
        Object valor = l.valor();
        l.espacios();
        if (!l.fin()) throw l.error("sobra texto después del JSON");
        return valor;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> leerObjeto(String texto) {
        Object v = leer(texto);
        if (!(v instanceof Map)) throw new IllegalArgumentException("se esperaba un objeto JSON");
        return (Map<String, Object>) v;
    }

    private static final class Lector {
        private final String s;
        private int i;

        Lector(String s) {
            // Quita el BOM si viene (PowerShell a veces lo agrega)
            this.s = s.startsWith("﻿") ? s.substring(1) : s;
        }

        boolean fin() { return i >= s.length(); }

        IllegalArgumentException error(String motivo) {
            return new IllegalArgumentException("JSON inválido en la posición " + i + ": " + motivo);
        }

        void espacios() {
            while (!fin() && Character.isWhitespace(s.charAt(i))) i++;
        }

        char ver() {
            if (fin()) throw error("el texto terminó antes de tiempo");
            return s.charAt(i);
        }

        void esperar(char c) {
            if (ver() != c) throw error("se esperaba '" + c + "'");
            i++;
        }

        Object valor() {
            char c = ver();
            return switch (c) {
                case '{' -> objeto();
                case '[' -> lista();
                case '"' -> texto();
                case 't' -> palabra("true", Boolean.TRUE);
                case 'f' -> palabra("false", Boolean.FALSE);
                case 'n' -> palabra("null", null);
                default -> numero();
            };
        }

        Object palabra(String p, Object v) {
            if (!s.startsWith(p, i)) throw error("palabra desconocida");
            i += p.length();
            return v;
        }

        Map<String, Object> objeto() {
            Map<String, Object> m = new LinkedHashMap<>();
            esperar('{');
            espacios();
            if (ver() == '}') { i++; return m; }
            while (true) {
                espacios();
                String clave = texto();
                espacios();
                esperar(':');
                espacios();
                m.put(clave, valor());
                espacios();
                if (ver() == ',') { i++; continue; }
                esperar('}');
                return m;
            }
        }

        List<Object> lista() {
            List<Object> l = new ArrayList<>();
            esperar('[');
            espacios();
            if (ver() == ']') { i++; return l; }
            while (true) {
                espacios();
                l.add(valor());
                espacios();
                if (ver() == ',') { i++; continue; }
                esperar(']');
                return l;
            }
        }

        String texto() {
            esperar('"');
            StringBuilder b = new StringBuilder();
            while (true) {
                char c = ver();
                i++;
                if (c == '"') return b.toString();
                if (c != '\\') { b.append(c); continue; }
                char e = ver();
                i++;
                switch (e) {
                    case '"' -> b.append('"');
                    case '\\' -> b.append('\\');
                    case '/' -> b.append('/');
                    case 'b' -> b.append('\b');
                    case 'f' -> b.append('\f');
                    case 'n' -> b.append('\n');
                    case 'r' -> b.append('\r');
                    case 't' -> b.append('\t');
                    case 'u' -> {
                        if (i + 4 > s.length()) throw error("escape \\u incompleto");
                        b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                    }
                    default -> throw error("escape desconocido");
                }
            }
        }

        Object numero() {
            int inicio = i;
            if (ver() == '-') i++;
            while (!fin() && "0123456789.eE+-".indexOf(s.charAt(i)) >= 0) i++;
            String t = s.substring(inicio, i);
            if (t.isEmpty() || t.equals("-")) throw error("valor desconocido");
            try {
                if (t.matches("-?\\d+")) return Long.parseLong(t);
                return new BigDecimal(t);
            } catch (NumberFormatException ex) {
                throw error("número ilegible: " + t);
            }
        }
    }

    // ---------------------------------------------------------------- escribir

    public static String escribir(Object valor) {
        StringBuilder b = new StringBuilder();
        escribir(b, valor);
        return b.toString();
    }

    private static void escribir(StringBuilder b, Object v) {
        if (v == null) {
            b.append("null");
        } else if (v instanceof String t) {
            texto(b, t);
        } else if (v instanceof BigDecimal d) {
            b.append(d.toPlainString());
        } else if (v instanceof Number || v instanceof Boolean) {
            b.append(v);
        } else if (v instanceof Map<?, ?> m) {
            b.append('{');
            boolean primero = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!primero) b.append(',');
                primero = false;
                texto(b, String.valueOf(e.getKey()));
                b.append(':');
                escribir(b, e.getValue());
            }
            b.append('}');
        } else if (v instanceof List<?> l) {
            b.append('[');
            for (int k = 0; k < l.size(); k++) {
                if (k > 0) b.append(',');
                escribir(b, l.get(k));
            }
            b.append(']');
        } else {
            texto(b, v.toString());
        }
    }

    private static void texto(StringBuilder b, String t) {
        b.append('"');
        for (int k = 0; k < t.length(); k++) {
            char c = t.charAt(k);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        b.append('"');
    }

    // ------------------------------------------------------- ayudas de lectura

    /** Construye un objeto con pares clave, valor: Json.objeto("ok", true, "id", 3). */
    public static Map<String, Object> objeto(Object... pares) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int k = 0; k + 1 < pares.length; k += 2) m.put((String) pares[k], pares[k + 1]);
        return m;
    }

    public static String texto(Map<String, Object> m, String clave) {
        Object v = m.get(clave);
        return v == null ? null : v.toString();
    }

    @SuppressWarnings("unchecked")
    public static List<Object> lista(Map<String, Object> m, String clave) {
        Object v = m.get(clave);
        return v instanceof List ? (List<Object>) v : List.of();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> comoObjeto(Object v) {
        return v instanceof Map ? (Map<String, Object>) v : null;
    }
}
