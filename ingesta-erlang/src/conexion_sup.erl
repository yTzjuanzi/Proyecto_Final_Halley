-module(conexion_sup).
-behaviour(supervisor).
-export([start_link/0, nueva/1, init/1]).

start_link() ->
    supervisor:start_link({local, ?MODULE}, ?MODULE, []).

nueva(Socket) ->
    supervisor:start_child(?MODULE, [Socket]).

%% 'temporary': una conexión caída no se reinicia; el emisor se reconecta.
init([]) ->
    Hijo = #{id => conexion, start => {conexion, start_link, []},
             restart => temporary},
    {ok, {#{strategy => simple_one_for_one}, [Hijo]}}.
