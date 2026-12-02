# Halley-7: cómo ejecutar el sistema completo

## Un solo comando

```powershell
.\iniciar.cmd
```

Hace, en orden (cada paso se puede repetir sin dañar nada):

| Paso | Componente | Qué hace |
|---|---|---|
| 1 | — | Revisa GHC, SWI-Prolog, Erlang, rebar3, PostgreSQL, Java; puertos libres; conexión a la base |
| 2 | C1 (Haskell) | Integra los 8 archivos de `datos/` en `salida/evidencia.json` |
| 3 | PostgreSQL | Crea o actualiza las tablas: `db/001_c3.sql` a `db/004_c6.sql` |
| 4 | C5 (Java + PostgreSQL) | Compila Java, pone la evidencia original bajo custodia y sella la cadena |
| 5 | C6 (Haskell) | Compila el informe del caso |
| 6 | C3 (Erlang) | Abre el receptor de lecturas en vivo, puerto 7003 (ventana aparte) |
| 7 | C4 (Java + C2 Prolog) | Abre el servidor de investigadores, puerto 7004 (ventana aparte) |

## Después de iniciar

| Para | Comando |
|---|---|
| Un investigador (una ventana por cada uno) | `.\investigador.cmd ana` |
| Enviar lecturas en vivo | `.\simular.cmd demo 16 500` (corrida, cantidad, pausa en ms) |
| Verificar que nada fue alterado | `.\custodio.cmd verificar` |
| Registrar una corrección | `.\custodio.cmd corregir --agencia "..." --fuente tarjetas --puerta P4 --segundos -300 --motivo "..."` |
| Reconstruir respuestas pasadas | `.\custodio.cmd reconstruir todas` |
| Informe del caso | `informe` en la consola del investigador |
| Detener todo | `.\detener.cmd` |

## Requisitos (una sola vez)

- GHC, SWI-Prolog, Erlang/OTP 27 + rebar3, PostgreSQL, JDK 21 o superior.
- Usuario y base de PostgreSQL (ver `ingesta-erlang/README.md`):
  `psql -U postgres -c "CREATE USER halley PASSWORD '...'"` y `psql -U postgres -c "CREATE DATABASE halley OWNER halley"`.
- Copiar `config.ejemplo.ps1` como `config.local.ps1` y poner la contraseña (si no, se pregunta).
- La primera vez se necesita internet: rebar3 descarga `epgsql` y `java/build.ps1` descarga el driver JDBC.

## Cómo se comunican las partes

    datos/ ──C1 Haskell──> salida/evidencia.json ──C5 cargar──> PostgreSQL (c5_*)
    simulador ──TCP 7003──> C3 Erlang ──> PostgreSQL (evento_vivo, resultado_vivo)
    investigador ──TCP 7004──> C4 Java ──lee versiones──> PostgreSQL
                                   └── stdin/stdout ──> C2 Prolog (swipl --servicio)
                                   └── "informe" ──> C6 Haskell ──psql──> PostgreSQL ──> informes/*.html
    Todo lo que entra a la base queda en la cadena de huellas de C5 (c5_cadena).
