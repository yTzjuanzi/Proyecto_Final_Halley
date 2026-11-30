{-# LANGUAGE OverloadedStrings #-}

-- | C6: producir el informe del caso. Este archivo es el único borde de IO:
--   pide el expediente a la base, llama al núcleo puro y escribe el resultado.
--
-- > informe [--solicita NOMBRE] [--salida CARPETA] [--no-registrar]
-- > informe --expediente ARCHIVO.json [--fecha TEXTO]     (sin base: para probar el núcleo puro)
--
--   1. pregunta a PostgreSQL: SELECT c6_expediente()   (con psql, un solo documento JSON)
--   2. lo lee con el analizador JSON de C1 (Halley.Json) y lo convierte en un Expediente
--   3. arma el HTML (puro) y lo escribe en CARPETA/informe_caso_<fecha>.html
--   4. lo guarda en la base (c6_informe), que calcula su SHA-256 y lo sella en la cadena
module Main (main) where

import Control.Exception (evaluate)
import Control.Monad (unless, when)
import qualified Data.Text as T
import qualified Data.Text.IO as TIO
import Data.Time (defaultTimeLocale, formatTime, getCurrentTime)
import Halley.Informe.Expediente
import Halley.Informe.Html
import Halley.Json (analizar)
import System.Directory (createDirectoryIfMissing, makeAbsolute)
import System.Environment (getArgs, getEnvironment, lookupEnv)
import System.Exit (ExitCode (..), exitFailure)
import System.FilePath ((</>))
import System.IO
import System.Process

main :: IO ()
main = do
  mapM_ (`hSetEncoding` utf8) [stdout, stderr]
  args <- getArgs
  let solicita = opcion "--solicita" "consola" args
      salida = opcion "--salida" "informes" args
      desdeArchivo = opcion "--expediente" "" args
      registrar = "--no-registrar" `notElem` args && null desdeArchivo

  -- 1. El expediente, en una sola consulta (una sola foto de la base), o desde un archivo.
  bd <- configuracion
  crudo <-
    if null desdeArchivo
      then psql bd ["-c", "SELECT c6_expediente()"] ""
      else withFile desdeArchivo ReadMode $ \h -> do
        hSetEncoding h utf8
        t <- hGetContents h
        _ <- evaluate (length t)
        pure t
  ex <- case analizar (T.pack crudo) >>= leerExpediente of
    Left motivo -> do
      hPutStrLn stderr ("No se pudo leer el expediente: " <> T.unpack motivo)
      exitFailure
    Right e -> pure e

  -- 2 y 3. El informe (puro) y el archivo.
  ahora <- getCurrentTime
  let fechaFija = opcion "--fecha" "" args
      generado = T.pack (if null fechaFija then formatTime defaultTimeLocale "%Y-%m-%d %H:%M:%S UTC" ahora else fechaFija)
      marca = if null fechaFija then formatTime defaultTimeLocale "%Y%m%d_%H%M%S" ahora else "fijo"
      html = informeHtml generado (T.pack solicita) ex
  createDirectoryIfMissing True salida
  archivo <- makeAbsolute (salida </> ("informe_caso_" <> marca <> ".html"))
  withFile archivo WriteMode $ \h -> do
    hSetEncoding h utf8
    hSetNewlineMode h noNewlineTranslation   -- el mismo texto que se guarda en la base
    TIO.hPutStr h html

  putStrLn ("Informe del caso escrito en: " <> archivo)
  mapM_ (putStrLn . ("  " <>) . T.unpack) (resumenConsola ex)

  -- 4. Constancia en la base.
  when registrar $ do
    let c = exCorte ex
        sql =
          T.concat
            [ "SELECT c6_registrar(", literal (T.pack solicita), ", "
            , T.pack (show (coVersion c)), ", ", T.pack (show (coCorreccion c)), ", "
            , T.pack (show (coEslabon c)), ", $c6informe$", html, "$c6informe$);\n"
            ]
    respuesta <- psql bd ["-f", "-"] (T.unpack sql)
    case words respuesta of
      [n, sha] -> do
        putStrLn ("Guardado en la base como informe " <> n <> " (c6_informe)")
        putStrLn ("  SHA-256: " <> sha)
      _ -> putStrLn ("Respuesta inesperada al guardar: " <> respuesta)
  unless registrar $ putStrLn "(No se guardó en la base: --no-registrar o --expediente)"

-- ---------------------------------------------------------------------------
-- Conexión: las mismas variables que C3 y C4.

data BaseDatos = BaseDatos
  { bdPsql :: String
  , bdHost :: String
  , bdPuerto :: String
  , bdNombre :: String
  , bdUsuario :: String
  , bdClave :: String
  }

configuracion :: IO BaseDatos
configuracion =
  BaseDatos
    <$> entorno "HALLEY_PSQL" "psql"
    <*> entorno "HALLEY_BD_HOST" "127.0.0.1"
    <*> entorno "HALLEY_BD_PUERTO" "5432"
    <*> entorno "HALLEY_BD_NOMBRE" "halley"
    <*> entorno "HALLEY_BD_USUARIO" "halley"
    <*> entorno "HALLEY_BD_CLAVE" ""

entorno :: String -> String -> IO String
entorno nombre porDefecto = do
  v <- lookupEnv nombre
  pure (case v of
          Just x | not (null x) -> x
          _ -> porDefecto)

-- | Ejecuta psql y devuelve lo que escribió. Texto en UTF-8 en ambos sentidos.
psql :: BaseDatos -> [String] -> String -> IO String
psql bd extra entrada = do
  ambiente <- getEnvironment
  let variables =
        ("PGPASSWORD", bdClave bd)
          : ("PGCLIENTENCODING", "UTF8")
          : filter ((`notElem` ["PGPASSWORD", "PGCLIENTENCODING"]) . fst) ambiente
      argumentos =
        ["-X", "-q", "-A", "-t", "-v", "ON_ERROR_STOP=1",
         "-h", bdHost bd, "-p", bdPuerto bd, "-U", bdUsuario bd, "-d", bdNombre bd]
          ++ extra
      proceso = (proc (bdPsql bd) argumentos)
        { std_in = CreatePipe, std_out = CreatePipe, std_err = CreatePipe, env = Just variables }
  (Just hEntrada, Just hSalida, Just hErrores, ph) <- createProcess proceso
  mapM_ (`hSetEncoding` utf8) [hEntrada, hSalida, hErrores]
  hSetNewlineMode hEntrada noNewlineTranslation
  hPutStr hEntrada entrada
  hClose hEntrada
  salida <- hGetContents hSalida
  _ <- evaluate (length salida)
  errores <- hGetContents hErrores
  _ <- evaluate (length errores)
  codigo <- waitForProcess ph
  case codigo of
    ExitSuccess -> pure salida
    ExitFailure n -> do
      hPutStrLn stderr ("psql terminó con error " <> show n <> ":")
      hPutStrLn stderr errores
      exitFailure

-- | Texto SQL entre comillas simples.
literal :: T.Text -> T.Text
literal t = "'" <> T.replace "'" "''" t <> "'"

opcion :: String -> String -> [String] -> String
opcion nombre porDefecto args = case dropWhile (/= nombre) args of
  (_ : v : _) -> v
  _ -> porDefecto
