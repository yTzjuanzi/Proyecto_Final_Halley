-module(normalizador_tests).
-include_lib("eunit/include/eunit.hrl").

%% Contexto mínimo escrito a mano, con la misma forma que la salida de C1.
ctx() ->
    P = fun(Id, Tarjeta, Accesos) ->
            #{<<"id">> => Id, <<"tarjeta">> => Tarjeta, <<"accesos">> => Accesos}
        end,
    Puerta = fun(Id, A, B) -> #{<<"id">> => Id, <<"a">> => A, <<"b">> => B} end,
    contexto:desde_json(
      #{<<"fecha_caso">> => <<"2041-06-14">>,
        <<"personas">> => [P(<<"petrov">>, <<"LP-04">>, [<<"P2">>, <<"P5">>, <<"P7">>]),
                           P(<<"vidal">>, <<"DV-02">>, [<<"P2">>, <<"P3">>])],
        <<"modulos">> => [#{<<"id">> => M} ||
                             M <- [<<"LAB-A">>, <<"LAB-B">>, <<"GEN">>, <<"RAD">>, <<"ALM">>]],
        <<"puertas">> => [Puerta(<<"P4">>, <<"LAB-B">>, <<"GEN">>),
                          Puerta(<<"P5">>, <<"GEN">>, <<"RAD">>)],
        <<"eventos">> =>
            [#{<<"id">> => <<"bitacora:3">>, <<"tipo">> => <<"nota_bitacora">>,
               <<"t0">> => 2254608000,
               <<"afirmaciones">> => [#{<<"tipo">> => <<"tarjeta_perdida">>,
                                        <<"persona">> => <<"petrov">>}]},
             #{<<"id">> => <<"temperatura:2">>, <<"tipo">> => <<"temperatura">>,
               <<"t0">> => 2254786200, <<"sensor">> => <<"T-ALM">>,
               <<"celsius">> => 12.0}]}).

evaluar(Fuente, Linea) ->
    normalizador:evaluar(ctx(), 1, iolist_to_binary(
        json:encode(#{<<"id">> => <<"x">>, <<"fuente">> => Fuente, <<"linea">> => Linea}))).

tarjeta_perdida_no_identifica_test() ->
    {usada, _, E, Avisos} =
        evaluar(<<"tarjetas">>, <<"2041-06-14T03:05:00,LP-04,P5,GEN,RAD,OK">>),
    ?assertEqual(<<"bitacora:3">>, maps:get(<<"tarjeta_reportada_perdida">>, E)),
    ?assertMatch([#{<<"tipo">> := <<"tarjeta_perdida">>}], Avisos).

denegado_sin_permiso_no_es_irregular_test() ->
    ?assertMatch({usada, _, _, []},
        evaluar(<<"tarjetas">>, <<"2041-06-14T03:05:00,DV-02,P4,LAB-B,GEN,DENEGADO">>)).

paso_sin_permiso_es_irregular_test() ->
    ?assertMatch({usada, _, _, [#{<<"tipo">> := <<"acceso_irregular">>}]},
        evaluar(<<"tarjetas">>, <<"2041-06-14T03:05:00,DV-02,P4,LAB-B,GEN,OK">>)).

alias_de_modulo_deja_aviso_test() ->
    {usada, _, E, Avisos} = evaluar(<<"presencia">>, <<"03.05;LAB_B;0">>),
    ?assertEqual(<<"LAB-B">>, maps:get(<<"modulo">>, E)),
    ?assertEqual(2, length(Avisos)).

sin_energia_no_es_cero_personas_test() ->
    {usada, _, E, _} = evaluar(<<"presencia">>, <<"01.40;*;SIN_ENERGIA">>),
    ?assertEqual(<<"presencia_sin_energia">>, maps:get(<<"tipo">>, E)),
    ?assertNot(maps:is_key(<<"personas">>, E)).

epoch_se_convierte_a_utc_test() ->
    {usada, _, E, []} = evaluar(<<"temperatura">>, <<"2254786800,T-ALM,12.1">>),
    ?assertEqual(<<"2041-06-14T01:40:00Z">>, maps:get(<<"desde">>, E)).

repetido_de_los_archivos_test() ->
    ?assertEqual({duplicada, <<"ya estaba en los archivos: temperatura:2">>},
        evaluar(<<"temperatura">>, <<"2254786200,T-ALM,12">>)).

corruptos_se_descartan_con_motivo_test_() ->
    [?_assertMatch({descartada, _}, evaluar(F, L)) ||
        {F, L} <- [{<<"tarjetas">>, <<"2041-06-14T0#:??,AK-0?,P2">>},
                   {<<"tarjetas">>, <<"2041-02-30T03:05:00,LP-04,P5,GEN,RAD,OK">>},
                   {<<"tarjetas">>, <<"2041-06-14T03:05:00,LP-04,P4,GEN,RAD,OK">>},
                   {<<"temperatura">>, <<"999999999999999999999,T-ALM,1.0">>},
                   {<<"temperatura">>, <<"2254786800,T-ALM,abc">>},
                   {<<"presencia">>, <<"25.00;GEN;1">>},
                   {<<"radio">>, <<"[03:00] Petrov: hola">>}]].

basura_no_rompe_test() ->
    ?assertMatch({descartada, _}, normalizador:evaluar(ctx(), 1, <<255, 0, 1>>)),
    ?assertEqual(null, conexion:identificador(<<"esto no es json">>)).

simulador_es_repetible_test() ->
    ?assertEqual(simulador:mensaje(<<"d">>, 5), simulador:mensaje(<<"d">>, 5)),
    ?assertEqual(simulador:linea(1), simulador:linea(8)).

identificador_demasiado_largo_test() ->
    Largo = binary:copy(<<"a">>, 5000),
    Mensaje = iolist_to_binary(json:encode(#{<<"id">> => Largo})),
    ?assertEqual(null, conexion:identificador(Mensaje)).
