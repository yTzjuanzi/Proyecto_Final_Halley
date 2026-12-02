package halley.c5;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import halley.c4.Json;

/**
 * Una corrección enviada por una agencia (fila de c5_correccion). Es un valor
 * inmutable: la corrección se registra aparte y nunca cambia la evidencia.
 *
 *   desfase_reloj  mueve "segundos" la hora de los eventos de "fuente" que
 *                  coinciden con "filtro" (por ejemplo {"puerta":"P4"}) o con "evento"
 *   anular_evento  la agencia declara que "evento" no es válido
 */
public record Correccion(
        long id,
        String agencia,
        String tipo,
        String fuente,
        Map<String, Object> filtro,
        String evento,
        Integer segundos,
        String motivo) {

    public Correccion {
        filtro = filtro == null ? Map.of() : Map.copyOf(filtro);
    }

    /** Las correcciones con id <= hasta, en orden de llegada. */
    public static List<Correccion> leer(Connection c, long hasta) throws SQLException {
        List<Correccion> lista = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement(
                "SELECT id, agencia, tipo, fuente, filtro::text, evento, segundos, motivo"
                + " FROM c5_correccion WHERE id <= ? ORDER BY id")) {
            st.setLong(1, hasta);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    lista.add(new Correccion(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            Json.leerObjeto(rs.getString(5)), rs.getString(6),
                            (Integer) rs.getObject(7), rs.getString(8)));
                }
            }
        }
        return lista;
    }

    /** ¿Esta corrección toca este evento? */
    boolean afecta(Map<String, Object> e) {
        if (evento != null && !evento.equals(e.get("id"))) return false;
        if (fuente != null && !fuente.equals(e.get("fuente"))) return false;
        for (var f : filtro.entrySet()) {
            if (!String.valueOf(f.getValue()).equals(String.valueOf(e.get(f.getKey())))) return false;
        }
        return true;
    }

    /** "C5-2 (Agencia Chilena): desfase de reloj de -300 s en tarjetas {puerta=P4}" */
    public String resumen() {
        String alcance = (fuente == null ? "" : fuente)
                + (filtro.isEmpty() ? "" : " " + Json.escribir(new java.util.TreeMap<>(filtro)))
                + (evento == null ? "" : " evento " + evento);
        return switch (tipo) {
            case "desfase_reloj" -> "C5-" + id + " (" + agencia + "): reloj desfasado, se mueve "
                    + (segundos > 0 ? "+" : "") + segundos + " s en " + alcance.trim();
            case "anular_evento" -> "C5-" + id + " (" + agencia + "): se anula " + alcance.trim();
            default -> "C5-" + id + " (" + agencia + "): " + tipo;
        };
    }
}
