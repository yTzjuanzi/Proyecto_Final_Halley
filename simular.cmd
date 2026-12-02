@echo off
rem Simulador de C3: corrida, cantidad de lecturas, pausa en ms. Ejemplo: simular.cmd demo 16 500
pushd "%~dp0ingesta-erlang"
erl -noshell -pa _build/default/lib/ingesta/ebin -run simulador main %*
popd
