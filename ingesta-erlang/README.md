# C3: recepción de la estación en vivo (Erlang)

Recibe lecturas de tarjetas, presencia y temperatura mientras llegan, las guarda en
PostgreSQL, las valida y las incorpora como evidencia. Incluye un simulador de la
estación con velocidad configurable.

## Flujo

    simulador --TCP, una línea JSON--> conexion --recibir_lectura--> lectura_viva
        ^                                 |                              |
        '------- confirmación ------------'                          pendientes
             (solo después de guardar)                                   v
                           evento_vivo + resultado_vivo <---------  procesador
                                          |
                                          '--> NOTIFY evidencia_nueva

Mensaje:       {"id":"demo-1","fuente":"tarjetas","linea":"2041-06-14T03:05:10,JS-01,P7,GEN,ALM,OK"}
Confirmación:  {"ok":true,"id":"demo-1","estado":"guardada"}

| Confirmación | Significado |
|---|---|
| guardada | La lectura quedó almacenada |
| repetida | El mismo id y contenido ya estaban almacenados |
| conflicto | El mismo id llegó con otro contenido |

La confirmación indica que la lectura se recibió. Su validez queda en `resultado_vivo`
como `usada`, `duplicada` o `descartada`, con el motivo cuando no se usa.

## Cómo se evita perder lecturas

| Si falla | Qué ocurre |
|---|---|
| El procesador | La lectura ya está guardada; al reiniciarse toma las pendientes |
| La base de datos | No hay confirmación y el emisor reintenta |
| El receptor | El emisor reintenta el mismo mensaje al reconectarse |
| La entrega de la confirmación | El reintento se reconoce como `repetida` |

## Paradigma

- Un proceso aislado por cada conexión: el fallo de una no detiene a las demás.
- Supervisores que reinician el procesador y el receptor.
- "Let it crash": si la base falla al guardar, la conexión termina sin confirmar.
  El procesador, en cambio, reintenta la conexión sin terminar.
- Paso de mensajes: el receptor avisa al procesador sin esperar respuesta.
- Concordancia de patrones para interpretar las lecturas en `normalizador`, un módulo puro.

## Requisitos

- Erlang/OTP 27 o superior y rebar3 (descarga `epgsql` la primera vez).
- PostgreSQL. Probado en Windows con la versión 18.
- El archivo `salida/evidencia.json` generado por el integrador.

## Preparación (PowerShell, desde la raíz del repositorio)

```powershell
psql -U postgres -c "CREATE USER halley PASSWORD 'SU_CLAVE'"
psql -U postgres -c "CREATE DATABASE halley OWNER halley"
psql -h 127.0.0.1 -U halley -d halley -v ON_ERROR_STOP=1 -f db/001_c3.sql
```

## Ejecución

```powershell
cd ingesta-erlang
rebar3 compile
$env:HALLEY_BD_CLAVE = [System.Net.NetworkCredential]::new('', (Read-Host 'Clave de halley' -AsSecureString)).Password
erl -noshell -pa _build/default/lib/ingesta/ebin _build/default/lib/epgsql/ebin -s ingesta_app arrancar
```

En otra terminal, dentro de `ingesta-erlang`:

```powershell
erl -noshell -pa _build/default/lib/ingesta/ebin -run simulador main demo 16 500
```

Los tres últimos valores son el nombre de la corrida, la cantidad de lecturas y la pausa
en milisegundos. Una pausa menor envía más rápido.

Variables opcionales: HALLEY_EVIDENCIA, HALLEY_PUERTO, HALLEY_IP, HALLEY_HOST,
HALLEY_BD_HOST, HALLEY_BD_PUERTO, HALLEY_BD_USUARIO, HALLEY_BD_NOMBRE.

## Pruebas

Pruebas del código, dentro de `ingesta-erlang`:

```powershell
rebar3 eunit
```

Pruebas del esquema, desde la raíz del repositorio y sobre una base recién creada:

```powershell
psql -U postgres -c "CREATE DATABASE halley_prueba"
psql -U postgres -d halley_prueba -v ON_ERROR_STOP=1 -f db/001_c3.sql -f db/pruebas_c3.sql
```

Pruebas en vivo:

| Prueba | Resultado |
|---|---|
| 16 lecturas con la base sin lecturas previas | 16 procesadas: 12 usadas, 2 descartadas y 2 duplicadas |
| Reenviar las mismas 16 | Todas `repetida`; no aumentan los registros |
| Detener PostgreSQL durante 60 lecturas | El simulador reintenta y continúa al volver la base; llegan las 60 |
| Terminar el receptor durante 40 lecturas | El simulador reintenta y continúa al arrancarlo; 40 recibidas y procesadas |

## Límites

- Cada lectura se valida por separado; no se analizan tendencias ni diferencias entre relojes.
- La presencia no trae fecha: se usa la del caso, así que no cubre el paso de la medianoche.
- Las tarjetas reportadas como perdidas se toman de `evidencia.json`.
- El simulador no guarda su avance en disco: si se reinicia, hay que repetir la misma corrida.
- No se cubre la pérdida del disco de la base de datos.
- Los disparadores impiden modificar o borrar registros, pero el dueño de la base puede quitarlos.

## Uso de IA

En el desarrollo de C3 se utilizó apoyo de IA (Claude).
