package halley.c4;

import java.util.List;

/**
 * Deja constancia en la base de datos de lo que hace C4: cada consulta con la
 * versión de evidencia que se usó y su respuesta, las suscripciones, las
 * alertas y su entrega. Con eso, cualquier respuesta pasada se puede
 * reconstruir (la evidencia de la versión V está en las tablas de C3).
 *
 * Los identificadores los genera Java, así que C4 sigue atendiendo aunque la
 * base esté caída: lo pendiente se escribe cuando vuelve.
 */
public interface Registro extends AutoCloseable {

    void consulta(String id, String investigador, Consultas.Resultado resultado);

    void suscripcion(Suscripcion s, String idConsulta);

    void cancelacion(String idSuscripcion);

    void alerta(Alerta a);

    void entrega(String idAlerta, String investigador);

    /** Al arrancar: suscripciones que siguen activas (para no perderlas si C4 se reinicia). */
    List<SuscripcionGuardada> suscripcionesActivas() throws Exception;

    /** Al arrancar: alertas creadas que nunca se entregaron. */
    List<AlertaGuardada> alertasPendientes() throws Exception;

    record SuscripcionGuardada(String id, String investigador, Pregunta pregunta,
                               long version, String respuesta) {}

    record AlertaGuardada(String id, String investigador, String mensaje) {}

    @Override
    default void close() {}

    /** Sin base de datos: no guarda nada (modo HALLEY_C4_SIN_BD=1). */
    final class Nulo implements Registro {
        public void consulta(String id, String investigador, Consultas.Resultado r) {}
        public void suscripcion(Suscripcion s, String idConsulta) {}
        public void cancelacion(String idSuscripcion) {}
        public void alerta(Alerta a) {}
        public void entrega(String idAlerta, String investigador) {}
        public List<SuscripcionGuardada> suscripcionesActivas() { return List.of(); }
        public List<AlertaGuardada> alertasPendientes() { return List.of(); }
    }
}
