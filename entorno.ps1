# Variables de entorno comunes de Halley-7. La usan iniciar.ps1 y custodio.ps1.
# La contraseña se lee de config.local.ps1 (no se sube a Git) o se pregunta.
$raiz = $PSScriptRoot
$config = Join-Path $raiz 'config.local.ps1'
if (Test-Path $config) { . $config }
if (-not $env:HALLEY_BD_CLAVE) {
    $env:HALLEY_BD_CLAVE = Read-Host "Contraseña del usuario 'halley' de PostgreSQL"
    Write-Host "      (Para no escribirla cada vez: copie config.ejemplo.ps1 como config.local.ps1)"
}
if (-not $env:HALLEY_BD_HOST)    { $env:HALLEY_BD_HOST = '127.0.0.1' }
if (-not $env:HALLEY_BD_PUERTO)  { $env:HALLEY_BD_PUERTO = '5432' }
if (-not $env:HALLEY_BD_NOMBRE)  { $env:HALLEY_BD_NOMBRE = 'halley' }
if (-not $env:HALLEY_BD_USUARIO) { $env:HALLEY_BD_USUARIO = 'halley' }
if (-not $env:HALLEY_SWIPL) {
    if (Get-Command swipl -ErrorAction SilentlyContinue) { $env:HALLEY_SWIPL = 'swipl' }
    elseif (Test-Path 'C:\Program Files\swipl\bin\swipl.exe') { $env:HALLEY_SWIPL = 'C:\Program Files\swipl\bin\swipl.exe' }
}

$env:PGPASSWORD         = $env:HALLEY_BD_CLAVE
$env:PGOPTIONS          = '-c client_min_messages=warning'   # sin los NOTICE de psql
$env:HALLEY_EVIDENCIA   = Join-Path $raiz 'salida\evidencia.json'
$env:HALLEY_DATOS       = Join-Path $raiz 'datos'
$env:HALLEY_PROLOG_MAIN = Join-Path $raiz 'PROLOG\main.pl'
$env:HALLEY_INFORME     = Join-Path $raiz 'informe-haskell\bin\informe.exe'
$env:HALLEY_SELLOS      = Join-Path $raiz 'custodia\sellos.txt'
$env:HALLEY_C4_CARPETA  = Join-Path $raiz 'salida\c4'
$env:HALLEY_C1_SRC      = Join-Path $raiz 'integrador-haskell\src'
Remove-Item Env:HALLEY_C4_SIN_BD -ErrorAction SilentlyContinue
