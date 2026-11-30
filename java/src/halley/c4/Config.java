package halley.c4;

import java.nio.file.Path;

/**
 * Configuración de C4. Todo sale de variables de entorno, con los mismos
 * nombres que usa C3 para la base de datos. Se ejecuta desde la raíz del repositorio.
 */
public record Config(
        Path evidencia,        // salida/evidencia.json (C1)
        Path carpetaTrabajo,   // salida/c4: instantáneas de evidencia
        String swipl,          // ejecutable de SWI-Prolog
        Path prologMain,       // PROLOG/main.pl (C2)
        String informe,        // ejecutable del informe del caso (C6)
        String ip,
        int puerto,
        boolean usarBase,
        String bdUrl,
        String bdUsuario,
        String bdClave) {

    public static Config desdeEntorno() {
        String host = entorno("HALLEY_BD_HOST", "127.0.0.1");
        String puertoBd = entorno("HALLEY_BD_PUERTO", "5432");
        String nombreBd = entorno("HALLEY_BD_NOMBRE", "halley");
        return new Config(
                Path.of(entorno("HALLEY_EVIDENCIA", "salida/evidencia.json")).toAbsolutePath(),
                Path.of(entorno("HALLEY_C4_CARPETA", "salida/c4")).toAbsolutePath(),
                entorno("HALLEY_SWIPL", "swipl"),
                Path.of(entorno("HALLEY_PROLOG_MAIN", "PROLOG/main.pl")).toAbsolutePath(),
                entorno("HALLEY_INFORME", "informe-haskell/bin/informe"),
                entorno("HALLEY_C4_IP", "127.0.0.1"),
                Integer.parseInt(entorno("HALLEY_C4_PUERTO", "7004")),
                !entorno("HALLEY_C4_SIN_BD", "").equals("1"),
                "jdbc:postgresql://" + host + ":" + puertoBd + "/" + nombreBd,
                entorno("HALLEY_BD_USUARIO", "halley"),
                entorno("HALLEY_BD_CLAVE", ""));
    }

    public static String entorno(String nombre, String porDefecto) {
        String v = System.getenv(nombre);
        return v == null || v.isBlank() ? porDefecto : v;
    }
}
