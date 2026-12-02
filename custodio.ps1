# C5 desde la raíz: .\custodio.cmd verificar | sellar | correcciones | corregir ... | reconstruir todas
. (Join-Path $PSScriptRoot 'entorno.ps1')
$cp = (Join-Path $PSScriptRoot 'java\out') + ';' + (Join-Path $PSScriptRoot 'java\lib\*')
& java -cp $cp halley.c5.Custodio @args
exit $LASTEXITCODE
