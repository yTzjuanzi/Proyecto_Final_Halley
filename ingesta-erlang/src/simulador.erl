%% Simulador de la estación. Envía una lectura, espera la confirmación y solo
%% entonces pasa a la siguiente. Sin confirmación, reintenta EL MISMO mensaje.
%%
%%   simulador:main([Corrida, Cantidad, PausaMs])
%%
%% La lectura número N siempre es igual: si el simulador se reinicia con el
%% mismo nombre de corrida, los reenvíos se reconocen y no se duplican.
-module(simulador).
-export([main/1, mensaje/2, linea/1]).

-define(ESPERA_MS, 3000).

main([Corrida, Cantidad, Pausa]) ->
    enviar(list_to_binary(Corrida), 1, list_to_integer(Cantidad),
           list_to_integer(Pausa), sin_conexion),
    halt(0);
main(_) ->
    io:format("uso: simulador:main([Corrida, Cantidad, PausaMs])~n"),
    halt(1).

enviar(_Corrida, N, Total, _Pausa, _Socket) when N > Total ->
    io:format("~b lecturas confirmadas~n", [Total]);
enviar(Corrida, N, Total, Pausa, Socket0) ->
    Mensaje = mensaje(Corrida, N),
    Socket = hasta_confirmar(Mensaje, Socket0),
    timer:sleep(Pausa),
    enviar(Corrida, N + 1, Total, Pausa, Socket).

hasta_confirmar(Mensaje, sin_conexion) ->
    Puerto = list_to_integer(os:getenv("HALLEY_PUERTO", "7003")),
    Host = os:getenv("HALLEY_HOST", "127.0.0.1"),
    case gen_tcp:connect(Host, Puerto,
                         [binary, {packet, line}, {active, false}], ?ESPERA_MS) of
        {ok, Socket} -> hasta_confirmar(Mensaje, Socket);
        {error, Razon} -> reintentar(Mensaje, Razon)
    end;
hasta_confirmar(Mensaje = {Id, Bytes}, Socket) ->
    case gen_tcp:send(Socket, [Bytes, $\n]) of
        ok ->
            case gen_tcp:recv(Socket, 0, ?ESPERA_MS) of
                {ok, Respuesta} ->
                    #{<<"ok">> := true, <<"id">> := Id, <<"estado">> := Estado} =
                        json:decode(Respuesta),
                    io:format("~s  ~s~n", [Id, Estado]),
                    Socket;
                {error, Razon} ->
                    gen_tcp:close(Socket),
                    reintentar(Mensaje, Razon)
            end;
        {error, Razon} ->
            gen_tcp:close(Socket),
            reintentar(Mensaje, Razon)
    end.

reintentar(Mensaje = {Id, _}, Razon) ->
    io:format("~s  sin confirmar (~p); se reintenta~n", [Id, Razon]),
    timer:sleep(1000),
    hasta_confirmar(Mensaje, sin_conexion).

mensaje(Corrida, N) ->
    Id = <<Corrida/binary, "-", (integer_to_binary(N))/binary>>,
    {Fuente, Linea} = linea(N),
    {Id, iolist_to_binary(
           json:encode(#{<<"id">> => Id, <<"fuente">> => Fuente, <<"linea">> => Linea}))}.

%% Empieza el 14/06/2041 a las 03:05:00 y avanza 10 s por lectura.
%% Cada 8 lecturas se repite el patrón, con problemas puestos a propósito.
linea(N) ->
    Seg = 3 * 3600 + 5 * 60 + 10 * N,
    H = Seg div 3600, M = (Seg rem 3600) div 60, S = Seg rem 60,
    Iso = texto("2041-06-14T~2..0b:~2..0b:~2..0b", [H, M, S]),
    Hm = texto("~2..0b.~2..0b", [H, M]),
    Epoch = integer_to_binary(2254780800 + Seg),     % 2254780800 = 14/06/2041 00:00 UTC
    case N rem 8 of
        1 -> {<<"tarjetas">>, <<Iso/binary, ",JS-01,P7,GEN,ALM,OK">>};
        2 -> {<<"temperatura">>, <<Epoch/binary, ",T-ALM,-7.2">>};
        3 -> {<<"presencia">>, <<Hm/binary, ";LAB_B;0">>};           % alias
        4 -> {<<"tarjetas">>, <<Iso/binary, ",LP-04,P5,GEN,RAD,OK">>}; % perdida
        5 -> {<<"temperatura">>, <<Epoch/binary, ",T-EXT,-39.4">>};
        6 -> {<<"tarjetas">>, <<Iso/binary, ",DV-02,P4,LAB-B,GEN,DENEGADO">>};
        7 -> {<<"tarjetas">>, <<"2041-06-14T0#:??,AK-0?,P2">>};       % corrupta
        0 -> linea(N - 7)                       % mismo hecho que la lectura N-7
    end.

texto(Formato, Args) -> iolist_to_binary(io_lib:format(Formato, Args)).
