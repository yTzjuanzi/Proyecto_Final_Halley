%% Toma las lecturas guardadas que aún no tienen resultado, en orden de llegada.
%% La cola ES la base de datos: si este proceso muere, no se pierde nada.
%% Hay un solo procesador, así que la evidencia se incorpora en serie.
-module(procesador).
-behaviour(gen_server).
-export([start_link/1, despertar/0]).
-export([init/1, handle_call/3, handle_cast/2, handle_info/2]).

-define(REVISAR_CADA_MS, 1000).
-define(LOTE, 100).

start_link(Contexto) ->
    gen_server:start_link({local, ?MODULE}, ?MODULE, Contexto, []).

%% cast: quien avisa no espera, aunque el procesador esté caído.
despertar() -> gen_server:cast(?MODULE, despertar).

init(Contexto) ->
    %% epgsql enlaza la conexión con este proceso; si la BD cae no queremos
    %% morir en bucle (agotaría al supervisor), sino reintentar con calma.
    process_flag(trap_exit, true),
    self() ! revisar,
    {ok, #{contexto => Contexto, bd => sin_conexion}}.

handle_call(_Mensaje, _De, Estado) -> {reply, ignorado, Estado}.

handle_cast(despertar, Estado) -> {noreply, procesar(Estado)}.

handle_info(revisar, Estado0) ->
    Estado = procesar(Estado0),
    erlang:send_after(?REVISAR_CADA_MS, self(), revisar),
    {noreply, Estado};
handle_info({'EXIT', Bd, _}, Estado = #{bd := Bd}) ->
    {noreply, Estado#{bd := sin_conexion}};
handle_info(_Otro, Estado) ->
    {noreply, Estado}.

procesar(Estado = #{bd := sin_conexion}) ->
    case bd:conectar() of
        {ok, Bd} -> procesar(Estado#{bd := Bd});
        {error, _} -> Estado
    end;
procesar(Estado = #{bd := Bd, contexto := Contexto}) ->
    case bd:pendientes(Bd, ?LOTE) of
        {ok, []} -> Estado;
        {ok, Filas} ->
            case procesar_filas(Bd, Contexto, Filas) of
                ok ->
                    %% Un lote lleno indica que puede quedar más.
                    length(Filas) =:= ?LOTE andalso despertar(),
                    Estado;
                {error, Razon} -> soltar(Estado, Razon)
            end;
        {error, Razon} -> soltar(Estado, Razon)
    end.

procesar_filas(_Bd, _Contexto, []) -> ok;
procesar_filas(Bd, Contexto, [{Seq, Crudo} | Resto]) ->
    case bd:registrar(Bd, Seq, evaluar(Contexto, Seq, Crudo)) of
        {ok, _} -> procesar_filas(Bd, Contexto, Resto);
        {error, Razon} -> {error, Razon}
    end.

%% Una lectura rara no puede bloquear la cola para siempre.
evaluar(Contexto, Seq, Crudo) ->
    try
        normalizador:evaluar(Contexto, Seq, Crudo)
    catch
        Clase:Error ->
            logger:error("lectura ~b: ~p:~p", [Seq, Clase, Error]),
            {descartada, <<"error interno al interpretar la lectura">>}
    end.

soltar(Estado = #{bd := Bd}, Razon) ->
    logger:warning("fallo de base de datos, se reintentara: ~p", [Razon]),
    try bd:cerrar(Bd) catch _:_ -> ok end,
    Estado#{bd := sin_conexion}.
