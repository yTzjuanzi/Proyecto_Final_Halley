package halley.c4;

/**
 * De dónde sale la evidencia. C4 no sabe si viene solo de los archivos o
 * también de la base de datos de C3: solo pide versiones.
 */
public interface FuenteEvidencia {

    /** La versión más reciente disponible (0 = solo los archivos de C1). */
    long ultimaVersion() throws Exception;

    /** Construye la instantánea con todo lo que había hasta esa versión. */
    Instantanea construir(long version) throws Exception;

    /** Nombre corto para los mensajes de consola. */
    String descripcion();
}
