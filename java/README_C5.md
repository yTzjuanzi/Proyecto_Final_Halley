# C5: custodiar la evidencia (PostgreSQL + Java)

**Estado:** el esquema SQL se probó en PostgreSQL 16 (carga, cadena, alteraciones detectadas,
pruebas_c5.sql). La lógica de correcciones se probó en Java. **Falta probar `Custodio`
con el driver JDBC real** (en nuestro entorno de prueba no estaba).

## Qué pide el enunciado y cómo se cumple

| Exigencia | Cómo |
|---|---|
| Guardar toda la evidencia | Los 8 archivos byte por byte, la integración de C1 y su contenido en tablas (personas, módulos, puertas, líneas leídas, eventos, problemas). Lo de C3 y C4 ya estaba en la base. |
| Demostrar que nadie la alteró | **Cadena de huellas** (`c5_cadena`): cada fila deja un eslabón con el SHA-256 de su contenido y el del eslabón anterior. `verificar` lo recalcula todo en Java. **Sellos** fuera de la base (`custodia/sellos.txt`). |
| La evidencia original nunca se modifica | Todas las tablas son de solo inserción (triggers). Si alguien igual la cambia (por ejemplo, quitando el trigger), `verificar` lo detecta. |
| Las correcciones se registran aparte | `c5_correccion`. La evidencia original no se toca: la corrección se aplica encima, sobre copias. |
| Responder con la original o con la corregida | C4 tiene dos instantáneas vigentes: `original` y `corregida`. El investigador elige con `modo corregida` / `modo original`. |
| Reconstruir cualquier respuesta pasada | `reconstruir`: arma otra vez la evidencia **solo desde la base**, comprueba la huella y le vuelve a preguntar a Prolog; compara el texto exacto. |

## Cómo funciona la cadena

    eslabón n:  contenido_sha256 = SHA-256( row_to_json(fila) )
                hash             = SHA-256( hash del eslabón n-1 | tabla | llave | contenido_sha256 )

- Un trigger `AFTER INSERT` en cada tabla custodiada agrega el eslabón **en la misma
  transacción** que la fila: si la fila no queda, el eslabón tampoco.
- Un candado (`pg_advisory_xact_lock(7005)`) hace que la cadena tenga un solo orden.
- Tablas custodiadas (lista en `c5_custodiada`, la misma que lee Java): las de C5, las de
  C3 (`lectura_viva`, `evento_vivo`, `resultado_vivo`, `conflicto_envio`) y las de C4
  (consultas, respuestas, suscripciones, alertas, entregas).
- Al instalar `003_c5.sql`, lo que ya estaba guardado entra a la cadena una vez.

| Si alguien... | `verificar` dice |
|---|---|
| cambia una fila (quitando el trigger de solo inserción) | `fila_alterada` |
| borra una fila | `fila_borrada` |
| mete una fila desactivando el trigger de la cadena | `fila_sin_sello` |
| cambia un eslabón | `eslabon_alterado` / `cadena_rota` |
| rehace la cadena entera para tapar el cambio | `sello_no_coincide` (el archivo de sellos está fuera de la base) |

Los triggers evitan accidentes; la cadena y los sellos son la **prueba**. Por eso el
archivo de sellos se le envía a las agencias: sin él, quien controle la base podría
rehacerlo todo.

## Correcciones

| Tipo | Qué hace | Ejemplo |
|---|---|---|
| `desfase_reloj` | Mueve la hora de los eventos de una fuente (todos, los que coinciden con un filtro, o uno solo) | lector de P4 adelantado 5 min: `--fuente tarjetas --puerta P4 --segundos -300` |
| `anular_evento` | La agencia declara inválido un evento | `--evento radio:9` |

- Se aplican en orden de llegada, con una **función pura** (`Correcciones.aplicar`) sobre
  copias de los eventos.
- El evento corregido conserva su texto `original` y anota en `notas` y `correcciones` qué
  se le hizo y por qué.
- Un evento anulado no desaparece sin rastro: queda como problema `COR-n`.
- Las alertas de C4 solo se ofrecen sobre la evidencia original (decisión de diseño:
  una corrección no es evidencia nueva).

## Archivos

| Archivo | Qué hace |
|---|---|
| `db/003_c5.sql` | Modelo, correcciones, cadena, sellos, triggers; sella lo que ya existía |
| `db/pruebas_c5.sql` | Pruebas del esquema (base de prueba) |
| `halley/c5/Custodio.java` | Programa de consola: cargar, sellar, verificar, corregir, anular, correcciones, reconstruir |
| `halley/c5/Carga.java` | Pone bajo custodia los archivos y la integración de C1, en una transacción |
| `halley/c5/Verificador.java` | Recalcula la cadena y cada fila; revisa los sellos |
| `halley/c5/Correccion.java` | Valor inmutable: una corrección |
| `halley/c5/Correcciones.java` | Función pura que aplica las correcciones |
| `halley/c5/Reconstructor.java` | Rehace respuestas pasadas solo desde la base |
| `halley/c5/BaseDatos.java` | Conexión con el mismo formato de texto que los triggers |
| `halley/c4/*` (cambios) | `Modo`, instantánea corregida, dos instantáneas vigentes, base desde `c5_integracion` |

## Ejecutar (PowerShell, desde la raíz)

```powershell
psql -h 127.0.0.1 -U halley -d halley -v ON_ERROR_STOP=1 -f db/003_c5.sql
.\java\build.ps1
$env:HALLEY_BD_CLAVE = '...'
java -cp "java/out;java/lib/*" halley.c5.Custodio cargar
java -cp "java/out;java/lib/*" halley.c5.Custodio sellar
java -cp "java/out;java/lib/*" halley.c5.Custodio verificar
java -cp "java/out;java/lib/*" halley.c5.Custodio corregir --agencia "Agencia Chilena" --fuente tarjetas --puerta P4 --segundos -300 --motivo "reloj del lector P4 adelantado 5 minutos"
java -cp "java/out;java/lib/*" halley.c5.Custodio correcciones
java -cp "java/out;java/lib/*" halley.c5.Custodio reconstruir todas
```

Variables: las de C4, más `HALLEY_DATOS` (carpeta de los 8 archivos, por defecto `datos`)
y `HALLEY_SELLOS` (por defecto `custodia/sellos.txt`).

En la consola del investigador (C4): `modo corregida`, luego `preguntar ...`; `modo original`
para volver.

## Modelo de datos (rúbrica: personas, módulos, fuentes, evidencia, consultas y respuestas)

    c5_fuente ─< c5_archivo                  (8 fuentes, cada archivo con su SHA-256)
    c5_integracion ─< c5_registro            (cada línea leída y su estado)
                   ─< c5_evento >─ c5_persona, c5_fuente
                   ─< c5_problema
    c5_modulo ─< c5_puerta ─< c5_acceso >─ c5_persona ─< c5_alias
    evento_vivo / resultado_vivo (C3)        → vista c5_evidencia (archivo + vivo)
    c5_correccion                            (aparte; nunca cambia la evidencia)
    c4_consulta >─ c4_respuesta (huella, clave), + modo y correcciones_hasta
    c5_cadena ─< c5_sello                    (prueba de no alteración)

## Paradigmas (para la sustentación)

- **Base de datos (relacional):** integridad con llaves, restricciones `CHECK`, triggers
  de solo inserción y la cadena dentro de la misma transacción. La custodia no depende
  de que un programa esté corriendo.
- **Java (orientado a objetos):** `Correccion` y `Instantanea` son valores inmutables
  (`record`); `Correcciones.aplicar` es una función pura; `Verificador` no confía en la
  base y recalcula con `MessageDigest` (JDK, sin bibliotecas). `Reconstructor` usa **las
  mismas clases** que C4 (`Instantanea`, `MotorProlog`): así se garantiza que reconstruir
  es exactamente lo mismo que responder.

## Borrador para la bitácora (revisar en grupo)

| Problema | Alternativas | Decisión | Prueba |
|---|---|---|---|
| Probar que nadie alteró nada | Solo triggers / firma de cada fila / cadena de huellas + sellos externos | Cadena + sellos: un trigger lo quita el dueño de la base; la cadena lo delata y el sello impide rehacerla. **Descartada:** solo triggers | Alterar una fila quitando el trigger: `verificar` la señala |
| Dónde calcular la huella | Java antes de insertar / trigger en la base | Trigger: también sella lo que escriben C3 (Erlang) y C4, sin cambiar su código | `pruebas_c5.sql`: cada fila tiene su eslabón |
| Texto de una fila para la huella | `row_to_json` / columnas a mano | `row_to_json`, con zona horaria UTC y bytea en hex fijos (si no, la misma fila da otro texto según la sesión) | Verificar con una sesión en hora de Bogotá: íntegra |
| Correcciones | Sobrescribir / columna "corregido" / tabla aparte aplicada al leer | Tabla aparte + función pura: la original nunca cambia y se puede responder con ambas | Misma pregunta en `modo original` y `modo corregida` |
| Reconstruir respuestas | Guardar solo el texto / rehacer desde la base | Rehacer: comprueba la huella y vuelve a preguntar a Prolog | `reconstruir todas`: N de N iguales |

## Límites

- La cadena serializa las escrituras de C3, C4 y C5 (un candado). Con este volumen no se nota.
- Cambiar el esquema de una tabla custodiada (por ejemplo, agregarle una columna) cambia el
  texto de sus filas y `verificar` lo marcará como alteración: hay que volver a sellar a propósito.
- Las correcciones de reloj mueven `t0`, `t1`, `desde`, `hasta` y `nominal`; no reinterpretan
  el texto `original`.
