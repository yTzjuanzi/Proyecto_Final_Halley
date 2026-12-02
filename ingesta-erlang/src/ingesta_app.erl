%% Arranque. La configuración llega por variables de entorno.
-module(ingesta_app).
-behaviour(application).
-export([arrancar/0, start/2, stop/1]).

arrancar() ->
    case application:ensure_all_started(ingesta, permanent) of
        {ok, _} ->
            io:format("C3 lista en el puerto ~b~n", [puerto()]);
        {error, Razon} ->
            io:format(standard_error, "No se pudo arrancar: ~p~n", [Razon]),
            halt(1)
    end.

start(_Tipo, _Args) ->
    %% Sin el contexto de C1 no se puede validar nada: mejor fallar al inicio.
    Ruta = os:getenv("HALLEY_EVIDENCIA", "../salida/evidencia.json"),
    case file:read_file(Ruta) of
        {ok, Bytes} ->
            Contexto = contexto:desde_json(json:decode(Bytes)),
            ingesta_sup:start_link(Contexto, puerto());
        {error, Razon} ->
            {error, {no_se_pudo_leer_la_evidencia_de_c1, Ruta, Razon}}
    end.

stop(_Estado) -> ok.

puerto() -> list_to_integer(os:getenv("HALLEY_PUERTO", "7003")).
