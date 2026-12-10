# La alerta se puede leer cuando la regla no midió nada

Dos defectos de la configuración de alerting provisionada, medidos el 2026-12-10 sobre el stack de dev
en `0b8c78c6`. El issue es **#1103**.

**Status**: implemented — la anotación guardada y el remedio reescrito, con las aserciones que
impiden que vuelvan a entrar. Lo único que este corte **no** observó —el texto renderizado dentro de
un aviso de error real— está declarado en el log en vez de contado como verde.

**Created**: 2026-12-10 · **Risk**: none — son dos archivos de configuración y las aserciones que los
protegen; no hay código de servicio, contrato ni dependencia nueva.

## Specs

**S1 — la anotación renderiza también cuando no hay medición.** Grafana expande las anotaciones de la
regla para el `DatasourceError` que levanta cuando la regla **no se pudo evaluar**, y esa notificación no
trae `job` ni `value`. Medido con la forma desnuda: `Error in expanding template … template: __alert_Server
error ratio above 1%…` y un mail con `[no value]` donde va la razón.

**S2 — el remedio documentado no puede tumbar Grafana.** Tanto `rules.yml` como `datasources.yml`
mandaban copiar el archivo del repo encima de la copia del volumen. Medido: el `uid` de un datasource no
se cambia en el lugar, la fila vieja conserva el aleatorio y Grafana no arranca (`invalid service state:
Failed … Datasource provisioning error: data source not found`, después crash loop).

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S1 | Guardar `summary` y `description` con `with $labels.job` y una rama `else` que nombre la evaluación fallida | `docker/config/grafana/alerting/rules.yml` |
| T2 | S2 | Reemplazar la receta falsa por la migración que funciona: recrear las filas con `deleteDatasources`, restaurar el archivo | `docker/config/grafana/datasources.yml`, `rules.yml` |
| T3 | S1, S2 | Aserciones en la suite: la guarda existe, hay `else`, y `humanizePercentage` sigue ahí | `docker/scripts/tests/grafana-alerting.test.sh` |

## Log

**L1** — pedido, verbatim: «si levanta el issue apruebalo y arreglalo».

**L2** — el rojo se midió **antes** de aplicar el fix, contra el archivo de la base: las aserciones nuevas
fallan ahí (`guarda con with: NO`, `else: NO`). Con el fix, la suite entera da **72 passed, 0 failed**.

**L3** — lo que el test no puede probar y se probó aparte: un Grafana **13.2.4** descartable, montando
estos dos archivos, provisiona con **0 errores** y guarda la regla con `datasourceUid: lc-prometheus` —o
sea que el uid declarado existe y la anotación es lo que este archivo dice. El primer intento falló por
**mi** arnés, no por el archivo: sin `GRAFANA_ALERT_EMAIL` el pase de provisioning se cae entero
(`could not find addresses in settings`), el modo de falla que el repo ya documenta.

**Lo que este corte NO prueba, dicho en vez de contado como verde**: no observé la anotación **renderizada**
en una notificación real de error. El throwaway no entra en ese estado —un datasource que no resuelve da
`NoData`, y `noDataState: OK` lo vuelve Normal, con `health: None` tras 160 s— y el intento de forzarlo
apuntando el datasource a un puerto muerto no matcheó la edición del archivo de prueba. Lo que queda
probado es la estructura y la aceptación por Grafana; el render en estado de error se cierra el día que
una regla se rompa de verdad en un entorno, y la guarda es la misma forma que Grafana documenta.
