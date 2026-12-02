package halley.c4;

/**
 * Con qué evidencia se responde (C5):
 *   ORIGINAL  = tal como se recuperó (archivos de C1 + lecturas en vivo de C3)
 *   CORREGIDA = la misma, con las correcciones de las agencias aplicadas encima
 * La evidencia original nunca cambia: la corregida es otra instantánea.
 */
public enum Modo {
    ORIGINAL, CORREGIDA;

    public String texto() {
        return name().toLowerCase();
    }

    public static Modo desde(String texto) {
        if (texto == null || texto.isBlank() || texto.equalsIgnoreCase("original")) return ORIGINAL;
        if (texto.equalsIgnoreCase("corregida")) return CORREGIDA;
        throw new IllegalArgumentException("evidencia desconocida: " + texto + " (use original o corregida)");
    }
}
