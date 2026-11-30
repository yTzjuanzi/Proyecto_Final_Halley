{-# LANGUAGE OverloadedStrings #-}

-- | El informe del caso como una página HTML. Todo es puro: el mismo expediente
--   (y la misma hora de generación) siempre da exactamente el mismo informe.
--
--   Secciones: 1 resumen, 2 línea de tiempo reconstruida, 3 lecturas en vivo,
--   4 problemas de las fuentes, 5 correcciones, 6 preguntas y respuestas con la
--   evidencia que las sostiene, 7 custodia.
module Halley.Informe.Html
  ( informeHtml
  , resumenConsola
  , conteoVeredictos
  , nombreVeredicto
  ) where

import Data.List (nub, sortOn)
import Data.Text (Text)
import qualified Data.Text as T
import Halley.Informe.Expediente

-- | El informe completo. "generado" y "solicita" vienen del borde de IO.
informeHtml :: Text -> Text -> Expediente -> Text
informeHtml generado solicita ex =
  T.concat
    [ cabecera ex
    , encabezado generado solicita ex
    , seccionResumen ex
    , seccionLineaDeTiempo ex
    , seccionVivos ex
    , seccionProblemas ex
    , seccionCorrecciones ex
    , seccionConsultas ex
    , seccionCustodia ex
    , "</main></body></html>\n"
    ]

-- | Unas líneas para la consola.
resumenConsola :: Expediente -> [Text]
resumenConsola ex =
  [ "Eventos en la línea de tiempo: " <> num (length (exEventos ex))
  , "Lecturas en vivo:              " <> num (length (exVivos ex))
  , "Problemas de las fuentes:      " <> num (length (exProblemas ex))
  , "Correcciones:                  " <> num (length (exCorrecciones ex))
  , "Preguntas respondidas:         " <> num (length (exConsultas ex))
  ]

-- ---------------------------------------------------------------------------
-- Secciones

cabecera :: Expediente -> Text
cabecera ex =
  T.concat
    [ "<!DOCTYPE html>\n<html lang=\"es\"><head><meta charset=\"utf-8\">"
    , "<title>Informe del caso Halley-7 - ", esc (caFecha (exCaso ex)), "</title>"
    , "<style>", estilo, "</style></head><body><main>\n"
    ]

encabezado :: Text -> Text -> Expediente -> Text
encabezado generado solicita ex =
  let c = exCorte ex
   in T.concat
        [ "<h1>Informe del caso Halley-7</h1>"
        , "<p class=\"sub\">Desaparición de la doctora Irene Valcárcel, noche del "
        , esc (caFecha (exCaso ex)), " (hora UTC)</p>"
        , "<table class=\"datos\">"
        , fila ["Generado", esc generado]
        , fila ["Solicitado por", esc solicita]
        , fila ["Evidencia incluida", "archivos de la integración " <> num' (caIntegracion (exCaso ex))
                  <> " + lecturas en vivo hasta la versión " <> num' (coVersion c)]
        , fila ["Correcciones registradas", "hasta la número " <> num' (coCorreccion c)]
        , fila ["Cadena de custodia", "hasta el eslabón " <> num' (coEslabon c)]
        , fila ["SHA-256 de la integración", "<code>" <> esc (caSha (exCaso ex)) <> "</code>"]
        , "</table>\n"
        ]

seccionResumen :: Expediente -> Text
seccionResumen ex =
  T.concat
    [ "<h2>1. Resumen</h2><ul>"
    , li (num (length (exEventos ex)) <> " eventos en la línea de tiempo reconstruida a partir de los archivos")
    , li (num (length (exVivos ex)) <> " lecturas en vivo incorporadas; "
          <> num (length (exNoUsadas ex)) <> " recibidas y no usadas (duplicadas o descartadas)")
    , li (num (length (exProblemas ex)) <> " problemas detectados en las fuentes; "
          <> num (length (exDescartados ex)) <> " líneas originales descartadas, cada una con su motivo")
    , li (num (length (exCorrecciones ex)) <> " correcciones enviadas por las agencias")
    , li (num (length (exConsultas ex)) <> " preguntas de " <> num (length investigadores)
          <> " investigadores (" <> esc (T.intercalate ", " investigadores) <> "); "
          <> num' (exAlertas ex) <> " alertas enviadas")
    , "</ul>"
    , if null (exConsultas ex) then "" else
        "<p>Veredictos: " <> T.intercalate " · "
          [ "<span class=\"v " <> clase v <> "\">" <> nombreVeredicto v <> "</span> " <> num n
          | (v, n) <- conteoVeredictos (exConsultas ex) ] <> "</p>"
    , "<p class=\"nota\">\"No\" significa que la evidencia lo descarta; \"No se puede saber\" significa que "
    , "la evidencia no alcanza para afirmarlo ni para descartarlo.</p>\n"
    ]
  where
    investigadores = nub (map cInvestigador (exConsultas ex))

seccionLineaDeTiempo :: Expediente -> Text
seccionLineaDeTiempo ex =
  T.concat
    [ "<h2>2. Línea de tiempo reconstruida</h2>"
    , "<p>Una sola noción de hora (UTC) y de identidad, integrada por C1 a partir de las seis fuentes. "
    , "El texto original de cada registro se muestra tal como se recuperó.</p>"
    , tabla
        ["Hora", "Precisión", "Fuente", "Persona", "Registro original", "Notas"]
        [ [ esc (evHora e), esc (evPrecision e), esc (evFuente e) <> "<br><small>" <> esc (evId e) <> "</small>"
          , maybe "" esc (evPersona e), "<code>" <> esc (evOriginal e) <> "</code>"
          , T.intercalate "<br>" (map esc (evNotas e)) ]
        | e <- exEventos ex ]
    ]

seccionVivos :: Expediente -> Text
seccionVivos ex
  | null (exVivos ex) = "<h2>3. Lecturas en vivo</h2><p>No se han recibido lecturas en vivo.</p>"
  | otherwise =
      T.concat
        [ "<h2>3. Lecturas en vivo</h2>"
        , "<p>Lecturas que la estación siguió transmitiendo, en el orden en que se incorporaron (C3).</p>"
        , tabla
            ["Versión", "Hora", "Fuente", "Registro original"]
            [ [num' (viVersion v), esc (viHora v), esc (viFuente v), "<code>" <> esc (viOriginal v) <> "</code>"]
            | v <- exVivos ex ]
        ]

seccionProblemas :: Expediente -> Text
seccionProblemas ex =
  T.concat
    [ "<h2>4. Problemas encontrados en las fuentes</h2>"
    , "<p>Líneas leídas por estado: "
    , T.intercalate ", " [esc e <> " " <> num' n | (e, n) <- exRegistros ex]
    , ". Ningún dato se descartó sin dejar rastro.</p>"
    , "<h3>4.1 Problemas detectados al integrar los archivos</h3>"
    , tabla
        ["Id", "Severidad", "Tipo", "Descripción", "Eventos"]
        [ [esc (prId p), esc (prSeveridad p), esc (prTipo p), esc (prDescripcion p), esc (T.intercalate ", " (prEventos p))]
        | p <- exProblemas ex ]
    , "<h3>4.2 Líneas originales descartadas</h3>"
    , if null (exDescartados ex) then "<p>Ninguna.</p>" else
        tabla
          ["Origen", "Texto original", "Motivo"]
          [ [esc (deOrigen d), "<code>" <> esc (deTexto d) <> "</code>", esc (T.intercalate "; " (deMotivos d))]
          | d <- exDescartados ex ]
    , "<h3>4.3 Lecturas en vivo no usadas</h3>"
    , if null (exNoUsadas ex) then "<p>Ninguna.</p>" else
        T.concat
          [ "<p>", resumenNoUsadas (exNoUsadas ex), "</p>"
          , tabla
              ["Versión", "Mensaje", "Estado", "Motivo"]
              [ [num' (nuVersion n), maybe "(ilegible)" esc (nuMensaje n), esc (nuEstado n), esc (nuMotivo n)]
              | n <- exNoUsadas ex ]
          ]
    , if exConflictos ex == 0 then "" else
        "<p>Envíos con un identificador repetido y contenido distinto: " <> num' (exConflictos ex) <> ".</p>"
    ]

resumenNoUsadas :: [NoUsada] -> Text
resumenNoUsadas ns =
  T.intercalate ", " [num n <> " " <> esc e | (e, n) <- contar (map nuEstado ns)]

seccionCorrecciones :: Expediente -> Text
seccionCorrecciones ex
  | null (exCorrecciones ex) =
      "<h2>5. Correcciones de las agencias</h2><p>No hay correcciones registradas. Todas las respuestas usan la evidencia original.</p>"
  | otherwise =
      T.concat
        [ "<h2>5. Correcciones de las agencias</h2>"
        , "<p>Se registran aparte: la evidencia original no se modifica. Cada respuesta indica si se dio con la "
        , "evidencia original o con la corregida.</p>"
        , tabla
            ["N.º", "Fecha (UTC)", "Agencia", "Corrección", "Motivo"]
            [ [num' (kId k), esc (kFecha k), esc (kAgencia k), describir k, esc (kMotivo k)]
            | k <- exCorrecciones ex ]
        ]
  where
    describir k = case kTipo k of
      "desfase_reloj" ->
        "Reloj desfasado: " <> maybe "" (\s -> segundosTxt s) (kSegundos k) <> " en "
          <> maybe "" esc (kFuente k)
          <> (if kFiltro k == "{}" then "" else " " <> esc (kFiltro k))
          <> maybe "" (\e -> " (evento " <> esc e <> ")") (kEvento k)
      "anular_evento" -> "Se anula el evento " <> maybe "" esc (kEvento k)
      otro -> esc otro
    segundosTxt s = (if s > 0 then "+" else "") <> num' s <> " s"

seccionConsultas :: Expediente -> Text
seccionConsultas ex
  | null (exConsultas ex) = "<h2>6. Preguntas y respuestas</h2><p>Todavía no se han hecho preguntas.</p>"
  | otherwise =
      T.concat
        ( "<h2>6. Preguntas y respuestas</h2>"
            : "<p>Cada respuesta es la que dio el motor lógico (C2) en ese momento, con la evidencia que la sostiene. "
            : "Todas se pueden reconstruir desde la base de datos (C5).</p>"
            : zipWith consulta [1 :: Int ..] (exConsultas ex)
        )

consulta :: Int -> Consulta -> Text
consulta i c =
  T.concat
    [ "<section class=\"consulta\">"
    , "<h3>6.", num i, " <code>", esc (cPregunta c), "</code></h3>"
    , "<p class=\"meta\">", esc (cInvestigador c), " · ", esc (cRecibida c), " UTC · evidencia ", esc (cModo c)
    , ", versión ", num' (cVersion c)
    , if cModo c == "corregida" then " (con correcciones hasta la " <> num' (cCorrecciones c) <> ")" else ""
    , " · huella <code>", esc (T.take 12 (cHuella c)), "</code></p>"
    , "<p><span class=\"v ", clase (cVeredicto c), "\">", nombreVeredicto (cVeredicto c), "</span> "
    , esc (cTexto c), "</p>"
    , if null (cEvidencia c) then "<p class=\"nota\">Sin evidencia citada.</p>" else
        "<details><summary>Evidencia que la sostiene (" <> num (length (cEvidencia c)) <> ")</summary>"
          <> tabla ["Id", "Registro original"]
               [ [esc (pbId p), "<code>" <> esc (pbOriginal p) <> "</code>"] | p <- sortOn pbId (cEvidencia c) ]
          <> "</details>"
    , if null (cSupuestos c) then "" else
        "<details><summary>Supuestos</summary><ul>" <> T.concat (map (li . esc) (cSupuestos c)) <> "</ul></details>"
    , "</section>\n"
    ]

seccionCustodia :: Expediente -> Text
seccionCustodia ex =
  T.concat
    [ "<h2>7. Custodia de la evidencia</h2>"
    , "<p>Toda la evidencia, las correcciones, las consultas y las respuestas están en una cadena de huellas "
    , "SHA-256 de ", num' (exEslabones ex), " eslabones. "
    , maybe "Todavía no hay sellos."
        (\s -> "Último sello: eslabón " <> num' (seN s) <> " (" <> esc (seFecha s) <> " UTC), hash <code>"
                 <> esc (seHash s) <> "</code>.")
        (exSello ex)
    , "</p><p class=\"nota\">Para comprobar que nada fue alterado: <code>Custodio verificar</code>. "
    , "Este informe también queda guardado y sellado en la base (tabla c6_informe).</p>\n"
    ]

-- ---------------------------------------------------------------------------
-- Funciones puras de apoyo

-- | Cuántas respuestas hay de cada veredicto, en un orden fijo.
conteoVeredictos :: [Consulta] -> [(Veredicto, Int)]
conteoVeredictos cs =
  [ (v, n) | v <- orden, let n = length (filter ((== v) . cVeredicto) cs), n > 0 ]
    ++ [ (v, n) | (v, n) <- contar' (filter (`notElem` orden) (map cVeredicto cs)) ]
  where
    orden = [Si, No, NoSePuedeSaber, NoValida]
    contar' vs = [ (v, length (filter (== v) vs)) | v <- nub vs ]

nombreVeredicto :: Veredicto -> Text
nombreVeredicto v = case v of
  Si -> "Sí"
  No -> "No"
  NoSePuedeSaber -> "No se puede saber"
  NoValida -> "Pregunta no válida"
  OtroVeredicto t -> esc t

clase :: Veredicto -> Text
clase v = case v of
  Si -> "si"
  No -> "no"
  NoSePuedeSaber -> "nps"
  NoValida -> "inv"
  OtroVeredicto _ -> "inv"

contar :: [Text] -> [(Text, Int)]
contar xs = [ (x, length (filter (== x) xs)) | x <- nub xs ]

tabla :: [Text] -> [[Text]] -> Text
tabla titulos filas
  | null filas = "<p>Ninguno.</p>"
  | otherwise =
      "<table><thead><tr>" <> T.concat [ "<th>" <> t <> "</th>" | t <- titulos ] <> "</tr></thead><tbody>"
        <> T.concat [ "<tr>" <> T.concat [ "<td>" <> c <> "</td>" | c <- f ] <> "</tr>" | f <- filas ]
        <> "</tbody></table>\n"

fila :: [Text] -> Text
fila celdas = "<tr>" <> T.concat [ "<td>" <> c <> "</td>" | c <- celdas ] <> "</tr>"

li :: Text -> Text
li t = "<li>" <> t <> "</li>"

num :: Int -> Text
num = T.pack . show

num' :: Integer -> Text
num' = T.pack . show

-- | Escapa el texto para HTML: los registros originales traen caracteres como < y &.
esc :: Text -> Text
esc = T.concatMap escapar
  where
    escapar ch = case ch of
      '&' -> "&amp;"
      '<' -> "&lt;"
      '>' -> "&gt;"
      '"' -> "&quot;"
      _ -> T.singleton ch

estilo :: Text
estilo =
  T.concat
    [ "body{font-family:Georgia,serif;color:#1d1d1f;background:#fbfaf7;margin:0}"
    , "main{max-width:1100px;margin:0 auto;padding:32px 24px 64px}"
    , "h1{font-size:30px;margin:0 0 4px}h2{margin-top:40px;border-bottom:2px solid #1d1d1f;padding-bottom:4px}"
    , "h3{font-size:17px;margin:22px 0 6px}.sub{color:#555;margin:0 0 18px}"
    , "table{border-collapse:collapse;width:100%;font-size:13px;margin:8px 0;font-family:Arial,sans-serif}"
    , "th,td{border:1px solid #d6d3cc;padding:5px 7px;vertical-align:top;text-align:left}"
    , "th{background:#ece9e2}table.datos td:first-child{width:220px;font-weight:bold}"
    , "code{font-family:Consolas,monospace;font-size:12px;word-break:break-all}"
    , ".nota{color:#555;font-size:13px}.meta{color:#555;font-size:13px;margin:0 0 6px}"
    , ".consulta{border-left:4px solid #b9b3a6;padding:2px 14px;margin:18px 0;background:#fff}"
    , ".v{display:inline-block;padding:1px 8px;border-radius:3px;font-family:Arial,sans-serif;font-size:12px;font-weight:bold}"
    , ".si{background:#dcefdc}.no{background:#f4d8d4}.nps{background:#f3ead0}.inv{background:#e4e4e4}"
    , "details{margin:4px 0 8px;font-family:Arial,sans-serif;font-size:13px}"
    , "@media print{details{display:block}details>*{display:block}body{background:#fff}}"
    ]
