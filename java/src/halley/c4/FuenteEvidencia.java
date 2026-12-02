package halley.c4;

/**
 * De dónde sale la evidencia. C4 no sabe si viene solo de los archivos o
 * también de la base de datos de C3 y C5: solo pide versiones.
 */
public interface FuenteEvidencia {

    /** La versión más reciente disponible (0 = solo los archivos de C1). */
    long ultimaVersion() throws Exception;

    /** La última corrección registrada por C5 (0 = ninguna). */
    default long ultimaCorreccion() throws Exception {
        return 0;
    }

    /** La instantánea con todo lo que había hasta esa versión y, si es CORREGIDA, hasta esa corrección. */
    Instantanea construir(long version, Modo modo, long correccionesHasta) throws Exception;

    /** Evidencia original hasta esa versión. */
    default Instantanea construir(long version) throws Exception {
        return construir(version, Modo.ORIGINAL, 0);
    }

    /** Nombre corto para los mensajes de consola. */
    String descripcion();
}
