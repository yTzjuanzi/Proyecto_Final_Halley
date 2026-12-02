%% Acepta conexiones y entrega cada una a su propio proceso.
-module(oyente).
-export([start_link/1, init/1]).

start_link(Puerto) ->
    proc_lib:start_link(?MODULE, init, [Puerto]).

init(Puerto) ->
    register(?MODULE, self()),
    %% Por defecto solo acepta conexiones de este mismo equipo.
    {ok, Ip} = inet:parse_address(os:getenv("HALLEY_IP", "127.0.0.1")),
    Opciones = [binary, {packet, line}, {buffer, 65536}, {active, false},
                {reuseaddr, true}, {ip, Ip}],
    case gen_tcp:listen(Puerto, Opciones) of
        {ok, Escucha} ->
            proc_lib:init_ack({ok, self()}),
            aceptar(Escucha);
        {error, Razon} ->
            proc_lib:init_fail({error, Razon}, {exit, normal})
    end.

aceptar(Escucha) ->
    {ok, Socket} = gen_tcp:accept(Escucha),
    {ok, Pid} = conexion_sup:nueva(Socket),
    case gen_tcp:controlling_process(Socket, Pid) of
        ok -> Pid ! socket_entregado;
        {error, _} -> gen_tcp:close(Socket)
    end,
    aceptar(Escucha).
