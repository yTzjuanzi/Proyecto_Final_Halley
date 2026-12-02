%% Árbol de supervisión. Si un proceso muere, se reinicia solo:
%%
%%   ingesta_sup
%%    |- conexion_sup   un proceso 'conexion' por emisor conectado
%%    |- procesador     valida lo pendiente e incorpora la evidencia
%%    |- oyente         acepta conexiones TCP
-module(ingesta_sup).
-behaviour(supervisor).
-export([start_link/2, init/1]).

start_link(Contexto, Puerto) ->
    supervisor:start_link({local, ?MODULE}, ?MODULE, {Contexto, Puerto}).

init({Contexto, Puerto}) ->
    Hijos =
        [#{id => conexion_sup, start => {conexion_sup, start_link, []},
           type => supervisor},
         #{id => procesador, start => {procesador, start_link, [Contexto]}},
         #{id => oyente, start => {oyente, start_link, [Puerto]}}],
    {ok, {#{strategy => one_for_one, intensity => 10, period => 10}, Hijos}}.
