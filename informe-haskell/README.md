# C6: producir el informe del caso (Haskell)

**Estado:** la parte SQL (`db/004_c6.sql`, `db/pruebas_c6.sql`) se probó en PostgreSQL 16.
La petición desde C4 (`informe`) se probó en Java. **El código Haskell no se ha compilado
todavía** (en nuestro entorno de prueba no había GHC): primer paso, compilarlo.

## Qué pide el enunciado

> Generar, cuando se solicite, el informe del caso: la línea de tiempo reconstruida, los
> problemas encontrados en las fuentes, las preguntas que se hicieron y sus respuestas con
> la evidencia que las sostiene.

| Sección del informe | De dónde sale |
|---|---|
| Línea de tiempo reconstruida | `c5_evento` (integración de C1) + lecturas en vivo (`evento_vivo`, C3) |
| Problemas de las fuentes | `c5_problema` (C1), líneas descartadas (`c5_registro`) y lecturas en vivo no usadas (C3) |
| Correcciones | `c5_correccion` (C5) |
| Preguntas y respuestas con su evidencia | `c4_consulta` + `c4_respuesta` (C4), con la respuesta exacta de Prolog (C2) |
| Custodia | `c5_cadena` y el último sello (C5) |

## Cómo funciona

    "informe" (consola del investigador, C4)  ──o──  informe.exe (a mano)
                         │
                         ▼
    1. psql: SELECT c6_expediente()     un documento JSON, en UNA consulta (una sola foto de la base)
    2. Halley.Json (de C1) → Expediente  tipos algebraicos, lectura pura (Either)
    3. informeHtml                       función pura: Expediente → HTML
    4. archivo informes/informe_caso_<fecha>.html
    5. c6_registrar(...)                 la base guarda el informe, calcula su SHA-256 y lo sella en la cadena (C5)

- **Núcleo puro, IO en el borde:** `Expediente.hs` y `Html.hs` no hacen IO. `app/Main.hs` es
  el único lugar que habla con la base, el reloj y los archivos.
- **Tipos algebraicos:** `Veredicto = Si | No | NoSePuedeSaber | NoValida | OtroVeredicto`.
  El informe distingue "No" (la evidencia lo descarta) de "No se puede saber".
- **Reutiliza C1:** el analizador JSON por combinadores (`Halley.Json`) es el mismo de C1.
- **Determinista:** el mismo expediente con la misma fecha da el mismo archivo, byte por byte
  (`--expediente` y `--fecha` permiten comprobarlo sin base).
- **Sin bibliotecas que descargar:** solo paquetes que vienen con GHC (`base`, `text`, `time`,
  `process`, `directory`, `filepath`). La base se consulta con `psql`, que viene con PostgreSQL.

## Archivos

| Archivo | Qué hace |
|---|---|
| `db/004_c6.sql` | `c6_expediente()`, tabla `c6_informe` (solo inserción, SHA-256, en la cadena), `c6_registrar` |
| `db/pruebas_c6.sql` | Pruebas del esquema (base de prueba) |
| `informe-haskell/src/Halley/Informe/Expediente.hs` | Tipos del expediente y su lectura (pura) |
| `informe-haskell/src/Halley/Informe/Html.hs` | El informe en HTML (puro) |
| `informe-haskell/app/Main.hs` | Borde de IO: psql, reloj, archivo |
| `informe-haskell/build.ps1` | Compila con GHC (usa `integrador-haskell/src` de C1) |
| `java/src/halley/c4/Informe.java` + cambios en `Sesion`, `Cliente`, `Config` | El investigador pide el informe con `informe` |

## Ejecutar (PowerShell, desde la raíz)

```powershell
psql -h 127.0.0.1 -U halley -d halley -v ON_ERROR_STOP=1 -f db/004_c6.sql
.\informe-haskell\build.ps1
$env:HALLEY_BD_CLAVE = '...'
.\informe-haskell\bin\informe.exe --solicita ana
```

Opciones: `--solicita NOMBRE` (por defecto `consola`), `--salida CARPETA` (por defecto
`informes`), `--no-registrar`, `--expediente ARCHIVO.json` y `--fecha TEXTO` (sin base).
Variables: las `HALLEY_BD_*` de C3 y C4, y `HALLEY_PSQL` si `psql` no está en el PATH.

Desde la consola del investigador (C4): `informe`. El servidor C4 necesita
`HALLEY_INFORME` con la ruta de `informe.exe` (por defecto `informe-haskell/bin/informe`).

## Paradigma funcional (para la sustentación)

- `informeHtml :: Text -> Text -> Expediente -> Text` es una función pura: el informe es una
  **transformación de datos**, que es justo lo que el paradigma funcional hace mejor.
- La lectura devuelve `Either Text Expediente`: un dato que falta es un valor (`Left`), no una
  excepción; `mapM` y `<$>`/`<*>` componen las lecturas.
- Por eso el informe es reproducible: el mismo expediente da el mismo informe, y su SHA-256
  queda guardado en la base.

## Borrador para la bitácora (revisar en grupo)

| Problema | Alternativas | Decisión | Prueba |
|---|---|---|---|
| Qué lenguaje hace el informe | Java (ya tiene C4 y C5) / Haskell | Haskell: el informe es una función pura de los datos, y así cada lenguaje tiene más peso | Informe generado; mismo expediente → mismo archivo |
| Cómo obtiene Haskell los datos | Biblioteca de PostgreSQL / psql / que Java exporte un archivo | `psql` con una sola función SQL: sin paquetes que descargar y una sola foto consistente de la base. **Descartada:** biblioteca (exige descargar paquetes de Hackage) | `pruebas_c6.sql` |
| Formato | Texto / Markdown / HTML | HTML: tablas, se imprime a PDF desde el navegador | Abrir el archivo |
| Trazabilidad del informe | Solo el archivo / guardarlo en la base | Guardarlo con su SHA-256 y sellarlo en la cadena de C5 | `Get-FileHash` del archivo = SHA-256 en `c6_informe` |
