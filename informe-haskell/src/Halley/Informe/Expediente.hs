{-# LANGUAGE OverloadedStrings #-}

-- | El expediente del caso: todo lo que va en el informe, como tipos algebraicos.
--   Se lee del JSON que entrega la base (función c6_expediente) con funciones
--   puras: si falta un dato, el resultado es 'Left' con el motivo, no una excepción.
module Halley.Informe.Expediente
  ( Expediente (..)
  , Caso (..)
  , Corte (..)
  , Evento (..)
  , Vivo (..)
  , Problema (..)
  , Descartado (..)
  , NoUsada (..)
  , Correccion (..)
  , Consulta (..)
  , Prueba (..)
  , Veredicto (..)
  , Sello (..)
  , leerExpediente
  , veredictoDe
  ) where

import Data.Text (Text)
import qualified Data.Text as T
import Halley.Json

data Expediente = Expediente
  { exCaso :: Caso
  , exCorte :: Corte
  , exEventos :: [Evento]
  , exVivos :: [Vivo]
  , exProblemas :: [Problema]
  , exDescartados :: [Descartado]
  , exRegistros :: [(Text, Integer)]
  , exNoUsadas :: [NoUsada]
  , exConflictos :: Integer
  , exCorrecciones :: [Correccion]
  , exConsultas :: [Consulta]
  , exAlertas :: Integer
  , exEslabones :: Integer
  , exSello :: Maybe Sello
  }

data Caso = Caso {caFecha :: Text, caIntegracion :: Integer, caSha :: Text}

-- | Hasta dónde llega el informe: versión en vivo, corrección y eslabón de la cadena.
data Corte = Corte {coVersion :: Integer, coCorreccion :: Integer, coEslabon :: Integer}

data Evento = Evento
  { evId :: Text
  , evFuente :: Text
  , evHora :: Text
  , evPrecision :: Text
  , evPersona :: Maybe Text
  , evOriginal :: Text
  , evNotas :: [Text]
  }

data Vivo = Vivo {viVersion :: Integer, viId :: Text, viFuente :: Text, viHora :: Text, viOriginal :: Text}

data Problema = Problema
  { prId :: Text
  , prTipo :: Text
  , prSeveridad :: Text
  , prDescripcion :: Text
  , prEventos :: [Text]
  }

data Descartado = Descartado {deOrigen :: Text, deTexto :: Text, deMotivos :: [Text]}

data NoUsada = NoUsada {nuVersion :: Integer, nuMensaje :: Maybe Text, nuEstado :: Text, nuMotivo :: Text}

data Correccion = Correccion
  { kId :: Integer
  , kAgencia :: Text
  , kTipo :: Text
  , kFuente :: Maybe Text
  , kFiltro :: Text
  , kEvento :: Maybe Text
  , kSegundos :: Maybe Integer
  , kMotivo :: Text
  , kFecha :: Text
  }

-- | Los cuatro veredictos de C2. 'No' es "falso"; 'NoSePuedeSaber' es otra cosa.
data Veredicto = Si | No | NoSePuedeSaber | NoValida | OtroVeredicto Text
  deriving (Eq, Show)

-- | Un evento que sostiene una respuesta: su id y su texto original.
data Prueba = Prueba {pbId :: Text, pbOriginal :: Text}

data Consulta = Consulta
  { cId :: Text
  , cInvestigador :: Text
  , cRecibida :: Text
  , cVersion :: Integer
  , cModo :: Text
  , cCorrecciones :: Integer
  , cHuella :: Text
  , cPregunta :: Text
  , cVeredicto :: Veredicto
  , cTexto :: Text
  , cEvidencia :: [Prueba]
  , cSupuestos :: [Text]
  }

data Sello = Sello {seN :: Integer, seHash :: Text, seFecha :: Text}

veredictoDe :: Text -> Veredicto
veredictoDe t = case t of
  "si" -> Si
  "no" -> No
  "no_se_puede_saber" -> NoSePuedeSaber
  "pregunta_no_valida" -> NoValida
  otro -> OtroVeredicto otro

-- ---------------------------------------------------------------------------
-- Lectura (pura)

type Leer a = Either Text a

leerExpediente :: JSON -> Leer Expediente
leerExpediente j = do
  caso <- requerido "caso" j >>= leerCaso
  corte <- requerido "corte" j >>= leerCorte
  eventos <- listaDe "eventos" j >>= mapM leerEvento
  vivos <- listaDe "vivos" j >>= mapM leerVivo
  problemas <- listaDe "problemas" j >>= mapM leerProblema
  descartados <- listaDe "descartados" j >>= mapM leerDescartado
  registros <- listaDe "registros" j >>= mapM leerRegistro
  noUsadas <- listaDe "no_usadas" j >>= mapM leerNoUsada
  conflictos <- entero' "conflictos" j
  correcciones <- listaDe "correcciones" j >>= mapM leerCorreccion
  consultas <- listaDe "consultas" j >>= mapM leerConsulta
  alertas <- entero' "alertas" j
  custodia <- requerido "custodia" j
  eslabones <- entero' "eslabones" custodia
  sello <- case campo "sello" custodia of
    Nothing -> Right Nothing
    Just JNulo -> Right Nothing
    Just s -> Just <$> leerSello s
  pure
    Expediente
      { exCaso = caso
      , exCorte = corte
      , exEventos = eventos
      , exVivos = vivos
      , exProblemas = problemas
      , exDescartados = descartados
      , exRegistros = registros
      , exNoUsadas = noUsadas
      , exConflictos = conflictos
      , exCorrecciones = correcciones
      , exConsultas = consultas
      , exAlertas = alertas
      , exEslabones = eslabones
      , exSello = sello
      }

leerCaso :: JSON -> Leer Caso
leerCaso j = Caso <$> texto' "fecha" j <*> entero' "integracion" j <*> texto' "sha256" j

leerCorte :: JSON -> Leer Corte
leerCorte j = Corte <$> entero' "version" j <*> entero' "correccion" j <*> entero' "eslabon" j

leerEvento :: JSON -> Leer Evento
leerEvento j =
  Evento
    <$> texto' "id" j
    <*> texto' "fuente" j
    <*> textoO "" "hora" j
    <*> textoO "" "precision" j
    <*> pure (opcional "persona" j)
    <*> textoO "" "original" j
    <*> textos "notas" j

leerVivo :: JSON -> Leer Vivo
leerVivo j =
  Vivo
    <$> entero' "version" j
    <*> textoO "" "id" j
    <*> textoO "" "fuente" j
    <*> textoO "" "hora" j
    <*> textoO "" "original" j

leerProblema :: JSON -> Leer Problema
leerProblema j =
  Problema
    <$> texto' "id" j
    <*> texto' "tipo" j
    <*> texto' "severidad" j
    <*> texto' "descripcion" j
    <*> textos "eventos" j

leerDescartado :: JSON -> Leer Descartado
leerDescartado j = Descartado <$> texto' "origen" j <*> texto' "texto" j <*> textos "motivos" j

leerRegistro :: JSON -> Leer (Text, Integer)
leerRegistro j = (,) <$> texto' "estado" j <*> entero' "cantidad" j

leerNoUsada :: JSON -> Leer NoUsada
leerNoUsada j =
  NoUsada
    <$> entero' "version" j
    <*> pure (opcional "mensaje" j)
    <*> texto' "estado" j
    <*> textoO "" "motivo" j

leerCorreccion :: JSON -> Leer Correccion
leerCorreccion j =
  Correccion
    <$> entero' "id" j
    <*> texto' "agencia" j
    <*> texto' "tipo" j
    <*> pure (opcional "fuente" j)
    <*> pure (maybe "{}" codificar (campo "filtro" j))
    <*> pure (opcional "evento" j)
    <*> pure (campo "segundos" j >>= aEntero)
    <*> texto' "motivo" j
    <*> textoO "" "fecha" j

leerConsulta :: JSON -> Leer Consulta
leerConsulta j = do
  r <- requerido "respuesta" j
  evidencia <- listaDe "evidencia" r >>= mapM leerPrueba
  Consulta
    <$> texto' "id" j
    <*> texto' "investigador" j
    <*> texto' "recibida" j
    <*> entero' "version" j
    <*> texto' "modo" j
    <*> entero' "correcciones" j
    <*> texto' "huella" j
    <*> pure (maybe (maybe "" codificar (campo "pregunta" j)) id (opcional "pregunta" r))
    <*> (veredictoDe <$> texto' "veredicto" j)
    <*> textoO "" "respuesta" r
    <*> pure evidencia
    <*> textos "supuestos" r

leerPrueba :: JSON -> Leer Prueba
leerPrueba j = Prueba <$> texto' "id" j <*> textoO "" "original" j

leerSello :: JSON -> Leer Sello
leerSello j = Sello <$> entero' "n" j <*> texto' "hash" j <*> textoO "" "fecha" j

-- ---------------------------------------------------------------------------
-- Ayudas

requerido :: Text -> JSON -> Leer JSON
requerido k j = maybe (Left ("falta el campo \"" <> k <> "\"")) Right (campo k j)

texto' :: Text -> JSON -> Leer Text
texto' k j = requerido k j >>= \v -> maybe (Left ("\"" <> k <> "\" no es texto")) Right (aTexto v)

textoO :: Text -> Text -> JSON -> Leer Text
textoO porDefecto k j = Right (maybe porDefecto id (opcional k j))

opcional :: Text -> JSON -> Maybe Text
opcional k j = campo k j >>= aTexto

entero' :: Text -> JSON -> Leer Integer
entero' k j = requerido k j >>= \v -> maybe (Left ("\"" <> k <> "\" no es un número")) Right (aEntero v)

listaDe :: Text -> JSON -> Leer [JSON]
listaDe k j = case campo k j of
  Nothing -> Right []
  Just JNulo -> Right []
  Just (JLista xs) -> Right xs
  Just _ -> Left ("\"" <> k <> "\" no es una lista")

textos :: Text -> JSON -> Leer [Text]
textos k j = map textoDe <$> listaDe k j
  where
    textoDe v = maybe (codificar v) id (aTexto v)

aTexto :: JSON -> Maybe Text
aTexto (JTexto t) = Just t
aTexto (JEntero i) = Just (T.pack (show i))
aTexto _ = Nothing

aEntero :: JSON -> Maybe Integer
aEntero (JEntero i) = Just i
aEntero (JNumero d) = Just (round d)
aEntero _ = Nothing
