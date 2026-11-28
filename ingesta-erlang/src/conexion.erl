%% Un proceso por emisor. REGLA CENTRAL: primero se guarda, después se confirma.
%%
%% "Let it crash": si la base de datos falla, este proceso muere sin confirmar,
%% el socket se cierra y el emisor reintenta. No hay confirmación falsa.
-module(conexion).
-export([start_link/1, init/1, identificador/1, respuesta/2]).

start_link(Socket) ->
    {ok, proc_lib:spawn_link(?MODULE, init, [Socket])}.

init(Socket) ->
    receive socket_entregado -> ok after 5000 -> exit(normal) end,
    {ok, Bd} = bd:conectar(),
    atender(Socket, Bd).

atender(Socket, Bd) ->
    case gen_tcp:recv(Socket, 0) of
        {ok, Datos} ->
            case binary:last(Datos) of
                $\n ->
                    Crudo = quitar_fin_de_linea(Datos),
                    Id = identificador(Crudo),
                    {ok, Estado} = bd:recibir(Bd, Id, Crudo),   % ya confirmado en disco
                    procesador:despertar(),                     % aviso sin esperar
                    ok = gen_tcp:send(Socket, [json:encode(respuesta(Id, Estado)), $\n]),
                    atender(Socket, Bd);
                _ ->
                    %% Línea más larga que el buffer o cortada: no se confirma.
                    logger:warning("linea incompleta (~b bytes); se cierra", [byte_size(Datos)]),
                    gen_tcp:close(Socket)
            end;
        {error, _} ->
            gen_tcp:close(Socket)
    end.

quitar_fin_de_linea(Datos) ->
    SinLf = binary:part(Datos, 0, byte_size(Datos) - 1),
    case SinLf =/= <<>> andalso binary:last(SinLf) =:= $\r of
        true -> binary:part(SinLf, 0, byte_size(SinLf) - 1);
        false -> SinLf
    end.

%% El id del mensaje, o 'null' si no se puede leer (igual se guarda).
%% PostgreSQL no admite el carácter nulo en texto.
identificador(Crudo) ->
    try json:decode(Crudo) of
        #{<<"id">> := Id} when is_binary(Id), Id =/= <<>>, byte_size(Id) =< 200 ->
            case binary:match(Id, <<0>>) of
                nomatch -> Id;
                _ -> null
            end;
        _ -> null
    catch
        error:_ -> null
    end.

respuesta(Id, Estado) ->
    #{<<"ok">> => true, <<"id">> => Id, <<"estado">> => Estado}.
