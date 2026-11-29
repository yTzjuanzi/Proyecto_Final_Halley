# Compila C4 (Java). Requiere JDK 21 o superior.
# Uso (desde cualquier carpeta):  .\java\build.ps1
# La primera vez descarga el driver de PostgreSQL (JDBC) a java/lib (necesita internet).
Push-Location $PSScriptRoot
try {
    $driver = "lib/postgresql-42.7.4.jar"
    if (-not (Test-Path $driver)) {
        New-Item -ItemType Directory -Force lib | Out-Null
        Write-Host "Descargando el driver JDBC de PostgreSQL..."
        Invoke-WebRequest "https://repo1.maven.org/maven2/org/postgresql/postgresql/42.7.4/postgresql-42.7.4.jar" -OutFile $driver
    }
    if (Test-Path out) { Remove-Item -Recurse -Force out }
    $fuentes = Get-ChildItem -Recurse -Filter *.java src | ForEach-Object { $_.FullName }
    javac -encoding UTF-8 -Xlint:all -d out $fuentes
    if ($LASTEXITCODE -ne 0) { throw "La compilación de C4 falló (ver los errores de arriba)" }
    Write-Host "C4 compilado en java/out"
}
finally {
    Pop-Location    # vuelve a la carpeta desde la que se llamó
}
