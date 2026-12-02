# C2 - Como funciona el motor de preguntas (Prolog)

## En pocas palabras

El motor recibe una pregunta sobre la noche del 14/06 y contesta cuatro cosas:

1. **Veredicto**: si, no o no se puede saber.
2. **Explicacion**: la respuesta en una frase.
3. **Evidencia**: las lineas de los archivos originales que sostienen la respuesta (por ejemplo `tarjetas:9`).
4. **Supuestos**: las reglas que tuvo que dar por ciertas para responder.

El camino completo es este:

```
salida/evidencia.json  -->  hechos de Prolog  -->  reglas  -->  veredicto + evidencia + supuestos
   (lo produce C1)          (convertir.pl)        (estacion, ubicacion, preguntas)     (presentar.pl)
```

## Los cuatro veredictos

| Veredicto | Que significa |
|---|---|
| `si` | La evidencia lo demuestra. |
| `no` | La evidencia lo descarta, y se puede demostrar. |
| `no_se_puede_saber` | La evidencia no alcanza ni para afirmarlo ni para descartarlo. |
| `pregunta_no_valida` | La pregunta nombra algo que no existe o esta mal escrita. |

Lo mas importante es no confundir **no** con **no se puede saber** (es lo que pide la rubrica 6):

- "Se puede ir de LAB-B a ALM en 3 minutos?" -> **no**. Hacen falta 2 pasillos y cada uno toma 2 minutos: minimo 4 minutos. Se puede demostrar.
- "Quien estuvo en ALM entre 01:50 y 02:00?" -> **no se puede saber**. Habia un corte de luz, las puertas se abrieron solas y no quedo registro: nadie se puede descartar.

## Las cinco preguntas

| Pregunta | Para que sirve | Ejemplo |
|---|---|---|
| `donde_pudo_estar(Persona, Hora)` | En que modulos pudo estar una persona a esa hora | `donde_pudo_estar('Irene', '01:45')` |
| `quien_pudo_estar(Modulo, Desde, Hasta)` | Quien pudo estar en un modulo en ese intervalo | `quien_pudo_estar('ALM', '01:50', '02:00')` |
| `recorrido_posible(Desde, Hasta, Minutos)` | Si la distancia permite ir de un modulo a otro en ese tiempo | `recorrido_posible('LAB-B', 'ALM', 3)` |
| `recorrido_sin_registro(Desde, Hasta, Minutos, Hora)` | Lo mismo, pero sin que la tarjeta propia quede registrada; mira las puertas, los cortes de luz y la hora | `recorrido_sin_registro('GEN', 'DOR', 5, '01:38')` |
| `quien_pudo_usar(Tarjeta, Hora)` | Quien pudo usar una tarjeta en ese momento | `quien_pudo_usar('LP-04', '01:39:47')` |

**Como se pueden escribir los nombres:**

- Personas: por id (`valcarcel`), por nombre (`'Irene Valcarcel'`) o por un apodo que C1 haya reconocido (`'Irene'`, `'la doctora'`, `jefe`, `'la glaciologa'`).
- Modulos: `'LAB-B'`, `lab_b` o por su nombre (`'Almacen'`).
- Da igual si se escriben con o sin tildes, en mayusculas o minusculas.

## Los archivos

Se cargan en este orden:

| Archivo | Para que sirve |
|---|---|
| `motor.pl` | Carga todos los demas archivos. |
| `convertir.pl` | **Entrada.** Lee `salida/evidencia.json` (de C1) y lo convierte en hechos de Prolog: personas, puertas, pasos con tarjeta, conteos de presencia, cortes de luz... Se hace una sola vez. |
| `util.pl` | Ayudas: entender horas (`'01:45'`) y nombres (`'Irene'` -> `valcarcel`, `lab_b` -> `'LAB-B'`). |
| `estacion.pl` | El plano de la estacion: que puertas conectan que modulos, como ir de un lado a otro y como cruzar una puerta sin dejar registro. |
| `ubicacion.pl` | Calcula donde pudo estar cada persona en cada momento. |
| `preguntas.pl` | **Logica.** Las 5 preguntas: revisa que los datos sean validos, decide el veredicto y pone un limite de tiempo a cada consulta. |
| `presentar.pl` | **Salida.** Escribe la respuesta en texto (consola) o en JSON (para Java). |
| `main.pl` | El programa: modos `--pregunta`, `--servicio` y `--demo`. |
| `pruebas.pl` | 22 pruebas automaticas con las deducciones clave del caso. |

## Las tres ideas del motor

### 1. Los hechos nunca cambian

Los hechos salen de la evidencia y se cargan una sola vez. En todo el motor **no hay `assert` ni `retract`**: las reglas solo consultan, nunca modifican nada.

Si llega evidencia nueva, no se cambia el Prolog que ya esta corriendo: Java abre otro proceso de Prolog con la evidencia nueva.

Para ver los hechos que se generaron:

```powershell
swipl -g "exportar_hechos('salida/evidencia.json','salida/hechos.pl')" -t halt PROLOG/motor.pl
```

### 2. Buscar caminos sin quedarse dando vueltas

Los modulos forman un anillo: COM -> DOR -> LAB-A -> LAB-B -> GEN -> RAD -> COM. Si la busqueda no tuviera cuidado, podria dar vueltas para siempre.

Para evitarlo, `camino/4` lleva una **lista de los modulos ya visitados** y nunca entra dos veces al mismo:

```prolog
\+ memberchk(Siguiente, Visitados)
```

Ademas, `cruce/6` tiene una regla para cada forma de cruzar una puerta **sin que la tarjeta propia quede registrada**:

| Forma | Cuando se puede |
|---|---|
| `sin_lector` | P1 y P6 no tienen lector: siempre |
| `palanca` | P8 tiene palanca de emergencia: siempre |
| `corte(Id)` | Puertas internas, mientras dura un corte de luz (se desbloquean) |
| `paso(Id)` | Justo cuando alguien abrio la puerta con una tarjeta que no lo identifica (por ejemplo LP-04, que estaba reportada perdida) |

Prolog prueba todas las formas (backtracking) y `primera_llegada/6` se queda con la que llega antes.

No hace falta probar caminos que repiten modulos: como una persona puede esperar en un modulo, volver a pasar por el mismo lugar nunca la hace llegar antes.

### 3. Donde pudo estar cada persona

Para cada persona el motor lleva un registro de la forma `e(Tiempo, Modulos, Evidencia)`, que se lee asi: "a esta hora, pudo estar en cualquiera de estos modulos, y esto lo demuestra".

El motor recorre la noche en orden (con `foldl/4`) y va actualizando ese conjunto de modulos:

| Que pasa | Que hace con el conjunto |
|---|---|
| Al principio de la noche | No se sabe nada: todos los modulos. |
| Pasa el tiempo entre dos datos | **Crece**: se agregan todos los modulos a los que pudo llegar caminando (`alcanzables/4`). |
| La persona usa su propia tarjeta | **Se fija**: queda en un solo modulo. |
| Llega un conteo de presencia | **Se reduce**: si un modulo tiene N personas y ya hay N que seguro estan ahi, nadie mas cabe. Si el modulo no tiene sensor o no hay lectura, no se descarta (`hay_lugar/4`). |

Para una hora exacta, `posibles_en/4` se queda con los modulos a los que la persona pudo llegar desde el dato anterior **y** desde los que todavia alcanza a llegar a tiempo al dato siguiente.

## De donde sale la evidencia de cada respuesta

Cada respuesta dice que lineas de los archivos originales la sostienen. Cada id, como `tarjetas:9` o `presencia:6`, es "archivo:numero de linea".

| Pregunta | Evidencia que muestra |
|---|---|
| Donde pudo estar una persona | El dato anterior y el siguiente sobre esa persona (su tarjeta o un conteo de presencia), mas todo lo que abrio puertas en ese intervalo: cortes de luz y pasos con tarjetas que no identifican a nadie (`aperturas_entre/3`). |
| Quien pudo estar en un modulo | Lo mismo, para cada persona. |
| Recorrido | Las lineas de `estacion.csv` de las puertas del camino (`origen_puerta/2`) y, si es sin registro, tambien el corte o el paso que abrio cada puerta. |
| Quien pudo usar una tarjeta | El registro del uso, el reporte de perdida (si lo hay) y donde pudo estar cada persona en ese momento. |

## Ejemplo paso a paso: quien uso la tarjeta perdida LP-04 a las 01:39:47?

La tarjeta LP-04 es de Lucas Petrov, pero el la reporto perdida, asi que la tarjeta no dice quien la uso. El motor lo deduce asi:

1. A las 01:30 el sensor cuenta **2 personas en GEN**. Las tarjetas muestran que ahi entraron Irene (`tarjetas:5`) y Marta (`tarjetas:4`). Ya son 2: nadie mas cabe en GEN.
2. Marta sale de GEN hacia RAD a las 01:35:02 (`tarjetas:7`). Queda solo Irene.
3. Todas las puertas de GEN tienen lector, habia luz y no hay mas registros: nadie mas entro.
4. A las 01:39:47 la tarjeta LP-04 abre P7 **desde GEN**. La unica persona que podia estar en GEN era Irene.

Veredicto: **si, fue Irene Valcarcel**, junto con los supuestos que se usaron para llegar a esa conclusion.

## Como correrlo

Desde la raiz del proyecto, despues de correr el integrador (C1):

Demostracion con varias preguntas:

```powershell
swipl PROLOG/main.pl --demo
```

Una pregunta:

```powershell
swipl PROLOG/main.pl --pregunta="quien_pudo_usar('LP-04','01:39:47')"
```

Las pruebas automaticas:

```powershell
swipl -g run_tests -t halt PROLOG/pruebas.pl
```

Desde la consola de Prolog:

```prolog
?- ['PROLOG/motor'].
?- cargar_evidencia('salida/evidencia.json').
?- preguntar(donde_pudo_estar('Irene', '01:45')).
```

**Modo servicio** (asi lo usa Java en C4): se envia una pregunta en JSON por linea y se recibe una respuesta en JSON por linea.

```
{"tipo":"quien_pudo_usar","tarjeta":"LP-04","hora":"01:39:47"}
```

Los campos de cada pregunta tienen el mismo nombre que sus argumentos: `persona`, `hora`, `modulo`, `desde`, `hasta`, `minutos`, `tarjeta`.

## Supuestos

Cada respuesta muestra los supuestos que uso:

- Con luz, quien cruza una puerta con lector deja un registro con su tarjeta.
- Sin luz, las puertas internas se desbloquean y los lectores no registran nada.
- P8 se puede abrir con la palanca de emergencia, sin dejar registro.
- Pasar de un modulo a otro toma 2 minutos. Un paso con tarjeta ocurre en el instante exacto del registro.
- Los conteos de presencia son correctos, pero no dicen quien es quien. El exterior no tiene sensor.
- Una tarjeta reportada perdida no identifica a quien la usa.
- Lo que dicen la radio y la bitacora se muestra, pero no se usa para descartar a nadie.
