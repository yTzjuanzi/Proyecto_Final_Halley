# Halley-7: levanta el sistema completo con un solo comando.
#
#   .\iniciar.cmd                 (o: powershell -ExecutionPolicy Bypass -File .\iniciar.ps1)
#
# En orden:
#   1. revisa que estén las herramientas (GHC, SWI-Prolog, Erlang, rebar3, PostgreSQL, Java)
#   2. C1  integra los 8 archivos de datos/ en salida/evidencia.json          (Haskell)
#   3.     crea o actualiza las tablas (db/001 a 004; no borra nada)         (PostgreSQL)
#   4. C5  pone la evidencia original bajo custodia y la sella                (Java + PostgreSQL)
#   5. C6  compila el informe del caso                                        (Haskell)
#   6. C3  abre el receptor de lecturas en vivo, puerto 7003                  (Erlang)
#   7. C4  abre el servidor de investigadores, puerto 7004                    (Java; usa C2, Prolog)
#
# Cada paso se puede repetir sin dañar nada. Para detener todo: .\detener.cmd

$ErrorActionPreference = 'Continue'   # los avisos de psql o GHC no deben detener el script
$raiz = $PSScriptRoot
Set-Location $raiz
New-Item -ItemType Directory -Force (Join-Path $raiz 'logs') | Out-Null

function Paso($n, $texto) { Write-Host ""; Write-Host "[$n/7] $texto" -ForegroundColor Cyan }
function Ok($texto)       { Write-Host "      ok  $texto" -ForegroundColor Green }
function Falla($texto) {
    Write-Host "      ERROR  $texto" -ForegroundColor Red
    Write-Host "      El sistema no se inició. Corrija lo anterior y vuelva a ejecutar .\iniciar.cmd" -ForegroundColor Red
    exit 1
}
function Revisar($texto) { if ($LASTEXITCODE -ne 0) { Falla $texto } }

function EsperarPuerto($puerto, $segundos) {
    $limite = (Get-Date).AddSeconds($segundos)
    while ((Get-Date) -lt $limite) {
        try {
            $c = New-Object System.Net.Sockets.TcpClient
            $c.Connect('127.0.0.1', $puerto)
            $c.Close()
            return $true
        } catch { Start-Sleep -Milliseconds 500 }
    }
    return $false
}

function PuertoOcupado($puerto) {
    return [bool](Get-NetTCPConnection -LocalPort $puerto -State Listen -ErrorAction SilentlyContinue)
}

Write-Host "=== Halley-7: sistema forense ===" -ForegroundColor White

# ---------------------------------------------------------------- configuración
. (Join-Path $raiz 'entorno.ps1')

# ------------------------------------------------------------------ 1. revisar
Paso 1 "Herramientas"
$faltan = @()
foreach ($h in @('ghc', 'erl', 'rebar3', 'psql', 'java', 'javac')) {
    if (Get-Command $h -ErrorAction SilentlyContinue) { Ok $h } else { $faltan += $h }
}
if ($env:HALLEY_SWIPL) { Ok "swipl ($env:HALLEY_SWIPL)" } else { $faltan += 'swipl (SWI-Prolog)' }
if ($faltan.Count -gt 0) { Falla ("Faltan: " + ($faltan -join ', ')) }
foreach ($carpeta in @('datos', 'integrador-haskell', 'PROLOG', 'ingesta-erlang', 'java', 'informe-haskell', 'db')) {
    if (-not (Test-Path (Join-Path $raiz $carpeta))) { Falla "Falta la carpeta $carpeta (¿está en la raíz del repositorio?)" }
}
if ((PuertoOcupado 7003) -or (PuertoOcupado 7004)) {
    Falla "Los puertos 7003 o 7004 ya están en uso: el sistema ya está corriendo. Use .\detener.cmd primero."
}
& psql -h $env:HALLEY_BD_HOST -p $env:HALLEY_BD_PUERTO -U $env:HALLEY_BD_USUARIO -d $env:HALLEY_BD_NOMBRE -Atqc "SELECT 1" | Out-Null
Revisar "No hay conexión con PostgreSQL (¿servicio encendido? ¿contraseña correcta?)"
Ok "PostgreSQL ($env:HALLEY_BD_USUARIO@$env:HALLEY_BD_HOST/$env:HALLEY_BD_NOMBRE)"

# ---------------------------------------------------------------------- 2. C1
Paso 2 "C1: integrar la evidencia (Haskell)"
& (Join-Path $raiz 'integrador-haskell\build.ps1')
Revisar "No compiló el integrador de C1"
& (Join-Path $raiz 'integrador-haskell\bin\integrador.exe') --datos datos --salida salida *> (Join-Path $raiz 'logs\c1.txt')
Revisar "El integrador de C1 falló (ver logs\c1.txt)"
Ok "salida\evidencia.json"

# ------------------------------------------------------------------ 3. tablas
Paso 3 "Base de datos: tablas de C3, C4, C5 y C6"
foreach ($sql in @('001_c3.sql', '002_c4.sql', '003_c5.sql', '004_c6.sql')) {
    & psql -h $env:HALLEY_BD_HOST -p $env:HALLEY_BD_PUERTO -U $env:HALLEY_BD_USUARIO -d $env:HALLEY_BD_NOMBRE `
        -q -v ON_ERROR_STOP=1 -f (Join-Path $raiz "db\$sql") | Out-Null
    Revisar "Falló db\$sql"
    Ok "db\$sql"
}

# ---------------------------------------------------------------------- 4. C5
Paso 4 "C5: custodiar la evidencia (Java + PostgreSQL)"
& (Join-Path $raiz 'java\build.ps1')
Revisar "No compiló Java (C4 y C5)"
$cp = (Join-Path $raiz 'java\out') + ';' + (Join-Path $raiz 'java\lib\*')
& java -cp $cp halley.c5.Custodio cargar
Revisar "No se pudo cargar la evidencia en la base"
& java -cp $cp halley.c5.Custodio sellar
Revisar "No se pudo sellar la cadena"

# ---------------------------------------------------------------------- 5. C6
Paso 5 "C6: informe del caso (Haskell)"
& (Join-Path $raiz 'informe-haskell\build.ps1')
Revisar "No compiló el informe de C6"

# ---------------------------------------------------------------------- 6. C3
Paso 6 "C3: receptor de lecturas en vivo (Erlang)"
$erlang = Join-Path $raiz 'ingesta-erlang'
Push-Location $erlang
& rebar3 compile
$codigo = $LASTEXITCODE
Pop-Location
if ($codigo -ne 0) { Falla "No compiló C3 (rebar3)" }
$c3 = Start-Process erl -WorkingDirectory $erlang -PassThru -ArgumentList @(
    '-noshell', '-pa', '_build/default/lib/ingesta/ebin', '_build/default/lib/epgsql/ebin',
    '-s', 'ingesta_app', 'arrancar')
if (-not (EsperarPuerto 7003 30)) { Falla "C3 no abrió el puerto 7003 (mire su ventana)" }
Ok "C3 escuchando en 127.0.0.1:7003 (ventana aparte)"

# ---------------------------------------------------------------------- 7. C4
Paso 7 "C4: servidor de investigadores (Java, con Prolog de C2)"
$c4 = Start-Process java -WorkingDirectory $raiz -PassThru -ArgumentList @('-cp', "`"$cp`"", 'halley.c4.Servidor')
if (-not (EsperarPuerto 7004 60)) { Falla "C4 no abrió el puerto 7004 (mire su ventana)" }
Ok "C4 escuchando en 127.0.0.1:7004 (ventana aparte)"

"$($c3.Id)`n$($c4.Id)" | Set-Content (Join-Path $raiz 'logs\procesos.txt')

Write-Host ""
Write-Host "=== Sistema listo ===" -ForegroundColor Green
Write-Host "  Investigador:            .\investigador.cmd ana      (otra ventana por cada investigador)"
Write-Host "  Lecturas en vivo:        .\simular.cmd demo 16 500   (corrida, cantidad, pausa en ms)"
Write-Host "  Verificar la custodia:   .\custodio.cmd verificar"
Write-Host "  Informe del caso:        escriba 'informe' en la consola del investigador"
Write-Host "  Detener todo:            .\detener.cmd"
