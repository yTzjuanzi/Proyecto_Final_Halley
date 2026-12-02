# Compila el informe del caso (C6) con GHC directamente: no requiere descargar paquetes.
# Reutiliza el analizador JSON de C1 (Halley.Json), que está en integrador-haskell/src.
# Uso (desde cualquier carpeta):  .\informe-haskell\build.ps1
# Si C1 está en otra carpeta:     $env:HALLEY_C1_SRC = "ruta\a\integrador-haskell\src"
Push-Location $PSScriptRoot
try {
    $c1 = if ($env:HALLEY_C1_SRC) { $env:HALLEY_C1_SRC } else { "..\integrador-haskell\src" }
    if (-not (Test-Path (Join-Path $c1 "Halley\Json.hs"))) {
        throw "No encuentro Halley\Json.hs de C1 en '$c1'. Ponga la ruta en `$env:HALLEY_C1_SRC"
    }
    New-Item -ItemType Directory -Force bin | Out-Null
    ghc -O1 -Wall -Wno-name-shadowing -Wno-unused-do-bind -isrc "-i$c1" -outputdir build -o bin/informe app/Main.hs
    if ($LASTEXITCODE -ne 0) { throw "La compilación del informe falló (ver los errores de arriba)" }
    Write-Host "C6 compilado en informe-haskell/bin"
}
finally {
    Pop-Location    # vuelve a la carpeta desde la que se llamó
}
