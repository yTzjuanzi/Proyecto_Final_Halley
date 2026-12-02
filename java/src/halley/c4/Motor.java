package halley.c4;

/**
 * Quien razona sobre la evidencia. La implementación real es MotorProlog (C2).
 * Debe ser DETERMINISTA: misma pregunta + misma instantánea = misma respuesta.
 */
public interface Motor extends AutoCloseable {

    Respuesta responder(Pregunta pregunta, Instantanea evidencia) throws Exception;

    /** Deja listo el motor para una instantánea nueva (antes de publicarla). */
    default void preparar(Instantanea evidencia) throws Exception {}

    @Override
    default void close() {}
}
