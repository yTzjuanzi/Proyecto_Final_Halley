# C4: atender a varios investigadores a la vez (Java)

**Estado:** compila con JDK 21. Probado con un Prolog simulado y con el esquema SQL en
PostgreSQL 16. **Falta probarlo con SWI-Prolog real, con C1 real y con el driver JDBC.**

## Qué hace

Varios investigadores trabajan al mismo tiempo. Cada uno puede:

- consultar la **línea de tiempo**,
- hacer **preguntas** (las responde Prolog, C2),
- pedir que se le **avise** cuando llegue evidencia nueva (de C3) que cambie la respuesta
  de una pregunta que ya hizo.

Dos investigadores que hacen la misma pregunta al mismo tiempo reciben la misma respuesta,
aunque en ese momento esté llegando evidencia.

## La idea central: instantáneas

Una **instantánea** es la evidencia tal como estaba en un momento:

    instantánea V = salida/evidencia.json (C1) + evento_vivo de C3 con version <= V

Es inmutable y tiene una **huella** (SHA-256 de su contenido). Toda pregunta se responde
contra UNA instantánea, y las respuestas se guardan por `(huella, pregunta)`:

- Misma pregunta + misma huella = misma respuesta. Si dos llegan a la vez, la segunda
  espera el MISMO cálculo de Prolog (`computeIfAbsent`), no hace otro.
- La instantánea vigente se cambia de un golpe (`AtomicReference`) y solo cuando Prolog ya
  la cargó. Una pregunta nunca ve evidencia a medias.
- La versión V se puede reconstruir siempre igual desde la base: así se explica cualquier
  respuesta pasada.

## Flujo

    investigador --TCP 7004, una línea JSON--> Sesion (un hilo virtual por investigador)
                                                  |
                                               Consultas --(huella, pregunta)--> MotorProlog
                                                  ^                              swipl PROLOG/main.pl --servicio
                                                  | publica instantánea               --evidencia=<instantánea>
    PostgreSQL (C3) --max(version)--> Vigilante --+
                                                  '--> Avisos --alerta--> solo el investigador suscrito
    Registro --cola, reintentos--> tablas c4_* (consultas, respuestas, suscripciones, alertas)

## Archivos

| Paso | Archivo | Qué hace |
|---|---|---|
| 1 | `Json.java` | JSON sin bibliotecas (leer y escribir) |
| 1 | `Config.java` | Variables de entorno (mismos nombres que C3) |
| 1 | `Instantanea.java` | Evidencia inmutable con versión y huella |
| 1 | `FuenteEvidencia.java` | Interfaz: de dónde sale la evidencia |
| 1 | `FuenteArchivo.java` | Solo los archivos de C1 (versión 0) |
| 1 | `Herramientas.java` | Pruebas por consola |
| 2 | `Pregunta.java`, `Respuesta.java` | Valores inmutables: qué se pregunta y qué dijo Prolog |
| 2 | `Motor.java` | Interfaz del motor lógico |
| 2 | `ProcesoProlog.java`, `MotorProlog.java` | Procesos de SWI-Prolog, hasta 4 por instantánea |
| 3 | `Consultas.java` | Respuestas consistentes entre investigadores |
| 3 | `Sesion.java`, `Servidor.java` | Servidor TCP, una sesión por investigador |
| 3 | `Cliente.java` | Consola del investigador |
| 4 | `FuentePostgres.java`, `Vigilante.java` | Evidencia en vivo de C3 |
| 5 | `Canal.java`, `Suscripcion.java`, `Alerta.java`, `Avisos.java` | Suscripciones y alertas |
| 6 | `Registro.java`, `RegistroPostgres.java`, `db/002_c4.sql`, `db/pruebas_c4.sql` | Constancia en la base |

## Requisitos

- JDK 21 o superior (`java -version`).
- SWI-Prolog (`swipl` en el PATH) y la carpeta `PROLOG/` de C2.
- `salida/evidencia.json` de C1.
- PostgreSQL con `db/001_c3.sql` (C3) y `db/002_c4.sql` (C4).
- `build.ps1` descarga el driver JDBC de PostgreSQL a `java/lib` la primera vez (necesita internet).

## Ejecutar (PowerShell, desde la raíz del repositorio)

```powershell
# Base de datos (una vez; misma base y usuario que C3)
$env:PGPASSWORD = 'ELIJAN_UNA'
psql -h 127.0.0.1 -U halley -d halley -v ON_ERROR_STOP=1 -f db/002_c4.sql

# Compilar
.\java\build.ps1

# Servidor C4
$env:HALLEY_BD_CLAVE = 'ELIJAN_UNA'
java -cp "java/out;java/lib/*" halley.c4.Servidor

# Un investigador por terminal
java -cp java/out halley.c4.Cliente ana
java -cp java/out halley.c4.Cliente beto
```

Sin base de datos (solo archivos de C1, sin evidencia en vivo ni registro):
`$env:HALLEY_C4_SIN_BD = '1'`.

Otras variables: `HALLEY_EVIDENCIA`, `HALLEY_SWIPL`, `HALLEY_PROLOG_MAIN`, `HALLEY_C4_PUERTO`
(7004), `HALLEY_C4_IP`, `HALLEY_C4_HOST` (cliente), `HALLEY_C4_CARPETA` (salida/c4) y las
`HALLEY_BD_*` de C3.

### Comandos del investigador

    tiempo 01:30 02:00                          línea de tiempo entre esas horas
    preguntar quien_pudo_estar ALM 01:50 02:00  pregunta a Prolog
    avisar quien_pudo_estar ALM 01:50 02:00     pregunta y pide alerta si cambia
    json {"tipo":"quien_pudo_usar","tarjeta":"LP-04","hora":"01:39:47"}
    modo corregida | modo original              con o sin las correcciones de C5
    informe                                     genera el informe del caso (C6)
    suscripciones | cancelar <id> | estado | salir

## Protocolo (TCP 7004, una línea JSON UTF-8 por mensaje)

| Petición | Respuesta |
|---|---|
| `{"op":"hola","investigador":"ana"}` (siempre primero) | `version`, `huella`, `suscripciones` |
| `{"op":"linea_de_tiempo","desde":"01:30","hasta":"02:00"}` (`desde`, `hasta` y `fuente` son opcionales) | `eventos` ordenados por hora |
| `{"op":"preguntar","pregunta":{...},"avisar":true}` | `consulta`, `version`, `huella`, `veredicto`, `respuesta` (la de C2), `suscripcion` |
| `{"op":"preguntar","pregunta":{...},"evidencia":"corregida"}` (también en `linea_de_tiempo`) | igual, con la evidencia corregida por C5 (ver `README_C5.md`) |
| `{"op":"suscripciones"}` / `{"op":"cancelar","suscripcion":"<id>"}` / `{"op":"estado"}` | |
| `{"op":"informe"}` | C4 lanza a C6 (Haskell) y devuelve `archivo` y `salida` (ver `informe-haskell/README.md`) |

Cada respuesta trae `"ok"`; si es `false`, trae `"error"`. Cada petición puede traer
`"ref"` y la respuesta la devuelve igual, porque las peticiones se atienden en paralelo y
las alertas pueden llegar en cualquier momento:

    {"tipo":"alerta","suscripcion":"...","pregunta":{...},"version_anterior":0,"version_nueva":7,
     "veredicto_anterior":"no_se_puede_saber","veredicto_nuevo":"si","respuesta":{...}}

"Evidencia que afecta a una pregunta" = evidencia que **cambia su respuesta** (veredicto,
detalle, evidencia citada o supuestos).

## Pruebas por pasos

| Paso | Comando | Esperado |
|---|---|---|
| 1 | `java -cp java/out halley.c4.Herramientas instantanea` | `Eventos: 56`, `Reproducible: true` |
| 2 | `java -cp java/out halley.c4.Herramientas preguntar quien_pudo_usar LP-04 01:39:47` | La misma respuesta que da `swipl PROLOG/main.pl --pregunta=...` |
| 3 | Servidor con `HALLEY_C4_SIN_BD=1` + dos clientes; luego `java -cp java/out halley.c4.Herramientas simultaneas 5 quien_pudo_estar ALM 01:50 02:00` | `las 5 respuestas son idénticas` |
| 4 | Servidor con base + simulador de C3; `estado` en un cliente | La versión y `eventos_vivos` crecen |
| 5 | Cliente A: `avisar ...`; cliente B: `preguntar ...`; correr el simulador | Solo A recibe la alerta |
| 6 | `psql ... -f db/001_c3.sql -f db/002_c4.sql -f db/pruebas_c4.sql` en una base de prueba | Todas las líneas `ok` |

## Robustez (sustentación)

| Prueba | Qué ocurre |
|---|---|
| Dos consultas simultáneas | Misma instantánea y mismo cálculo: texto idéntico (`Herramientas simultaneas`) |
| Se cae Prolog | El proceso se descarta y se relanza en la siguiente pregunta; límite de 20 s |
| Pregunta que no termina | Prolog la corta a los 10 s; C4 a los 20 s. Las demás usan otros procesos del grupo |
| Se cae PostgreSQL | C4 sigue respondiendo con la última instantánea; el registro guarda en cola y reintenta |
| Se reinicia C4 | Recupera de la base las suscripciones activas y las alertas sin entregar |
| Investigador desconectado | Su alerta queda pendiente y se entrega cuando vuelve a enviar `hola` |
| Se cae C3 | C4 no depende de C3: no llegan versiones nuevas, todo lo demás sigue |

## Paradigma orientado a objetos (para la sustentación)

- **Interfaces** para lo que puede cambiar: `FuenteEvidencia` (archivos o PostgreSQL),
  `Motor` (Prolog), `Registro` (PostgreSQL o nada), `Canal` (por dónde llegan las alertas).
  `Servidor.arrancar` recibe las implementaciones: se puede probar con otras.
- **Herencia** donde hay una relación real: `FuentePostgres` *es una* `FuenteArchivo` con
  eventos en vivo encima.
- **Inmutabilidad** con `record`: `Instantanea`, `Pregunta`, `Respuesta`, `Alerta`, `Config`.
  Lo que cambia (la instantánea vigente, la última respuesta de una suscripción) está
  encapsulado en una sola clase.
- **Concurrencia**: hilos virtuales (uno por investigador y por petición), `AtomicReference`,
  `ConcurrentHashMap`, `CompletableFuture`. Se usa `ReentrantLock` y no `synchronized` donde
  se espera, porque en Java 21 esperar dentro de `synchronized` "clava" el hilo real y puede
  trabar a todos los hilos virtuales (nos pasó en las pruebas).

## Límites

- Java repite la lista de tipos de pregunta de C2 (`Pregunta.FORMAS`) solo para la consola;
  la validación real la hace Prolog.
- Una alerta enviada a una conexión que se cortó sin avisar se pierde (TCP la acepta).
- Cada instantánea nueva lanza Prolog otra vez (se carga la evidencia completa). Con muchos
  eventos por segundo convendría agruparlos.
- `HALLEY_C4_SIN_BD=1` no guarda nada: es solo para probar.

## Borrador para la bitácora (revisar en grupo)

| Problema | Alternativas | Decisión | Prueba |
|---|---|---|---|
| Misma respuesta a la vez | Bloqueo global / versión por consulta / instantánea inmutable + caché | Instantánea + caché por huella: no frena a nadie y la base puede reconstruirla | `Herramientas simultaneas 5`: idénticas |
| Prolog con evidencia nueva | Agregar hechos con assert / relanzar Prolog por instantánea | Relanzar: C2 no usa assert ni retract (rúbrica, paradigma lógico) | Pregunta antes y después de una lectura en vivo |
| Enterarse de evidencia nueva | LISTEN/NOTIFY / consultar max(version) cada segundo | Consultar cada segundo: solo usa JDBC estándar y se recupera solo si la base se reinicia (con LISTEN se pierden los avisos mientras está caída). **Descartada:** LISTEN | Detener PostgreSQL y volver a iniciarlo |
| Un hilo por investigador | Hilos de plataforma / hilos virtuales | Virtuales: baratos, uno por petición | Varios clientes y una pregunta lenta |
| `synchronized` con hilos virtuales | `synchronized` / `ReentrantLock` | `ReentrantLock`: con `synchronized` el servidor se trabó en la prueba | Prueba de alertas antes y después |
| Qué cuenta como "afecta" | Llega un evento en el intervalo / cambia la respuesta | Cambia la respuesta: no molesta con evidencia que no cambia nada | Lectura fuera del intervalo: sin alerta |
