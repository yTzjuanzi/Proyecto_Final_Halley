# Detiene C3 y C4 (y los procesos de Prolog que abrió C4).
# Busca quién escucha en los puertos 7003 y 7004: así también detiene procesos que
# quedaron de una ejecución anterior.
$detenidos = 0
foreach ($puerto in @(7003, 7004)) {
    $conexiones = Get-NetTCPConnection -LocalPort $puerto -State Listen -ErrorAction SilentlyContinue
    foreach ($c in $conexiones) {
        $p = Get-Process -Id $c.OwningProcess -ErrorAction SilentlyContinue
        if ($p) {
            Write-Host "Deteniendo $($p.ProcessName) (puerto $puerto)"
            Stop-Process -Id $p.Id -Force
            $detenidos++
        }
    }
}
$archivo = Join-Path $PSScriptRoot 'logs\procesos.txt'
if (Test-Path $archivo) {
    foreach ($id in Get-Content $archivo) {
        if ($id -and (Get-Process -Id $id -ErrorAction SilentlyContinue)) { Stop-Process -Id $id -Force; $detenidos++ }
    }
    Remove-Item $archivo
}
Get-Process swipl -ErrorAction SilentlyContinue | Stop-Process -Force
if ($detenidos -eq 0) { Write-Host "No había nada corriendo." } else { Write-Host "Sistema detenido." }
