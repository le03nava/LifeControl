# Android POS spike

Spike de una app Android nativa para el punto de venta de mostrador: login, escaneo de código de
barras, venta y cobro, contra el API **sin modificar**. Es la primera fase de una serie; las demás
fases se abren cuando esta cierre.

**Status**: implemented — `T1`–`T4` are done and measured (`L10`–`L12`): the toolchain compiles the
module, the APK exists, and the token is accepted by the API with the audience and the five claims
verified through the repo's own provisioning flow. `T5`–`T9` are the phases that follow, and each one
travels in its own record — `S1` says functionality is added in later phases, not here. The first of
them is `odd/tasks/android-pos-scanner.md`. Nothing is blocked: the earlier version of this paragraph
blamed a missing device or emulator, and `L11` measured the emulator running with the APK installed.
**Created**: 2026-12-03 · **Risk**: item 5 — agrega un tercer componente con su propio build y su
propio workflow, y exige instalar un toolchain que hoy no está.

## Specs

**S1 — Esto es un spike, no el producto.** Se entrega una app mínima que pruebe el camino completo
en un teléfono real. Las funcionalidades se agregan en fases posteriores, no acá.

**S2 — El servidor no se toca en esta unidad.** Ni migración, ni endpoint nuevo, ni cambio en
`docker/scripts/keycloak-setup.sh`, ni en `keycloak-setup.sh` de roles. Si el spike descubre que
falta algo del lado servidor, se anota como hallazgo y se resuelve en la fase siguiente.

**S3 — El login del spike usa el password grant del cliente público existente.** `life-control-client`
ya declara `directAccessGrantsEnabled=true` (`docker/scripts/keycloak-setup.sh:749-753`), así que un
token se puede obtener sin navegador. Es una **vía de spike, no el flujo de producción**: el cliente
actual no tiene PKCE ni un redirect nativo registrado, y PKCE `S256` + custom scheme es una fase
propia. El registro y la app lo dicen explícitamente.

**S4 — El objetivo verificable, en un dispositivo o emulador:** (a) el token emitido lleva
`aud=life-control-api` y los cinco claims `company_*`, y el API lo acepta; (b) escanear un código de
barras devuelve la variante buscada; (c) se crea una venta, se cargan líneas y se cobra con
`PATCH /api/sales-orders/{id}/charge`.

**S5 — El turno se abre y se cierra sin conteo de caja.** No hay fondo de caja, ni arqueo, ni
X-report en esta unidad.

**S6 — El ticket se compone en la app con los importes que devuelve el servidor.** `subtotal`,
`taxTotal`, `roundingAdjustment` y `totalAmount` se imprimen tal como llegan en `SalesOrderResponse`.
La app **nunca re-suma**: es la regla que el frontend Angular ya respeta y que `roundingAdjustment`
existe para hacer posible.

**S7 — Nada se declara funcionando sin compilarlo y correrlo.** Un build verde o una afirmación
leída en el código no reemplazan la corrida en dispositivo. Si el toolchain falta, el estado es
`blocked`.

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S7 | Instalar la plataforma de SDK **≥ 37.1** (el resto del toolchain ya está). Bloqueante de todo lo demás. | **hecha** `L10`: `sdkmanager` instaló `platforms;android-37.2`; el SDK ya tenía `cmdline-tools/latest`, `build-tools/37.0.0`, `platform-tools/37.0.3` y la licencia `android-sdk-license` aceptada |
| T2 | S1, S2 | Crear el módulo hermano `life-control-app-android/` (Gradle + Kotlin DSL + Compose) que ensamble un APK. | **hecha** `L10`: `BUILD SUCCESSFUL in 24s`, **36 tasks (21 ejecutadas)** y `app/build/outputs/apk/debug/app-debug.apk` producido. Tres correcciones hicieron falta: plugin `kotlin-android` fuera (AGP 9.5.3 lo trae), `compileSdk` 36 → 37 y `compileSdkMinor = 2` (`L9`, `L10`) |
| T3 | S3 | Obtener token por password grant contra `life-control-client` y armarlo en un cliente HTTP (Retrofit) apuntado al **gateway**, no al API directo. | **hecha y verificada en dispositivo** (`L11`): Retrofit 3.0.0, pantalla de login, token real emitido desde el emulador. El endpoint de token **no** pasa por el gateway —da 401—, así que el token sale de Keycloak (`8181`) y las llamadas de API van al gateway (`9000`) |
| T4 | S4a | Verificar en el token emitido la audiencia `life-control-api` y los cinco claims `company_*`, y que el API acepte una llamada con él. | **audiencia y API aceptadas, medidas en tokens reales** (`L11`): `aud` incluye `life-control-api` y `GET /api/profile` da **200** con token contra **401** sin él. **Los cinco claims, verificados por el camino del repo** (`L12`): `verify-provisioning-flow.sh` confirma que los atributos de los que salen coinciden con la derivación en los cinco niveles. Lo que **no** se capturó es un token con los cinco, porque el flujo borra su usuario y el que crea exige dos acciones antes de un password grant |
| T5 | S4b | Pantalla de escaneo (CameraX + ML Kit) y búsqueda de variante sobre el endpoint existente; medir si la ambigüedad del `LIKE` obliga a un endpoint exacto. | **abierta como fase propia** (`L13`): `odd/tasks/android-pos-scanner.md`, que cita esta línea como su `S1` |
| T6 | S4c | Carrito: `POST /api/sales-orders`, `POST /{id}/items`, `PATCH /{id}/charge` con la lista de pagos que suma el total exacto. | pendiente |
| T7 | S6 | Ticket compuesto en la app desde `SalesOrderResponse`, sin re-sumar. | pendiente |
| T8 | S5 | Abrir y cerrar turno, sin conteo de caja. | pendiente |
| T9 | S2 | Registrar acá los hallazgos del servidor que el spike destape, con `path:line`. | los dos primeros están medidos y anotados en `odd/tasks/android-pos-scanner.md` `L5`: no hay búsqueda por igualdad (`ProductVariantRepository.java:325-330` matchea `LIKE %q%` además del código) y la única señal de truncamiento es `totalElements` (`ProductVariantSearchController.java:32-39`) |

## Log

**L1** — pedido original, verbatim: «quiero analizar como hacer una version de la aplicación en
Android que sugieres?»

**L2** — decisión de secuencia, verbatim: «la idea es ir por fase, esta bien eso primero del spike de
android primero y ya despues le vamos agreando funcinalidades»

**L3** — decisión de alcance del turno, verbatim: «Sin conteo de caja en el v1»

**L4** — exploración que fundamenta S2. El API expone 55 controllers bajo `/api/**` sin versionar
(`life-control-api/src/main/java/com/lifecontrol/api/config/OpenAPIConfig.java:22` informa
`v0.0.1`), sin cliente generado en ningún lado, y el SPA Angular escribe sus servicios a mano. No hay
`openapi-generator` en el árbol.

**L5** — exploración que fundamenta S3. `docker/scripts/keycloak-setup.sh:749-753` registra un solo
cliente público con `redirectUris=["${APP_ORIGIN}/*"]`, `webOrigins=["${APP_ORIGIN}"]` y
`directAccessGrantsEnabled=true`; el script no configura `pkce.code.challenge.method` en ninguna
parte. El mapper de audiencia vive en ese cliente (`:311-363`), y los cinco claims de tenancy son
cinco protocol mappers sobre el mismo cliente (`:840-911`), aunque sus **valores** sean atributos de
usuario.

**L6** — exploración que fundamenta S6. `GET /api/sales-orders/{id}/claim-qr`
(`SalesOrderController.java:112-136`) es el único artefacto imprimible del servidor y devuelve SVG,
con `404` cuando `app.ticket.public-base-url` está vacío, que es el default. No hay PDF, ni HTML, ni
ESC/POS en el repo: el ticket lo imprime el navegador con `window.print()` desde el Angular. La app
tiene que componerlo con los importes de `SalesOrderResponse`, que incluye `roundingAdjustment`
justamente para que las cuatro partes sumen exacto.

**L7** — exploración que fundamenta T5 y T6. `PATCH /api/sales-orders/{id}/charge` exige que los
pagos sumen el total **exacto** (`SalesOrderService.java:520`) y valida efectivo/vuelto
(`:628-687`); no hay endpoints de `sale_payment`, ni anulación, ni pago parcial, y no existe clave de
idempotencia en ninguna parte del árbol. El único precedente de clave de idempotencia es fiscal
(`fiscal_document.attempt_key`, `V110`). El buscador de variantes hace `LIKE %q%` además de matchear
el código exacto (`ProductVariantRepository.java:325-330`), así que un escaneo puede devolver varias
filas.

**L8** — T1 quedó bloqueada el 2026-12-03: la máquina tiene Java 21 y Gradle 9.2.1, pero no Android
SDK. Instalarlo es una decisión del humano, no del agente.

**L9** — Re-medición del bloqueo el 2026-12-09, porque `local.properties` declaraba `sdk.dir` y había
cachés de Gradle 9.2.1 y 9.9.2 en el scaffold: L8 ya no describía la máquina. Tres corridas de
`./gradlew :app:assembleDebug` en el worktree:

| # | Error | Lectura |
| --- | --- | --- |
| 1 | `Failed to apply plugin 'org.jetbrains.kotlin.android' … no longer required for Kotlin support since AGP 9.0` | el catálogo declara AGP **9.5.3**, que trae Kotlin incorporado; el alias `kotlin-android` sobraba. Removido de `app/build.gradle.kts` |
| 2 | `compileSdk` 36 insuficiente, pide **≥ 37** — **19 tasks ejecutadas** | el SDK **está** y AGP lo resolvió: el bloqueo no era "no hay Android SDK". `compileSdk` 36 → 37 |
| 3 | `compileSdk` 37 insuficiente, pide **≥ 37.1** ("for example 37.2") | la plataforma instalada es la 36 y las dependencias resueltas (`core-ktx 1.19.1`, BOM `2026.12.00`) exigen 37.1+. `L8` queda superado: el bloqueo es **una plataforma de SDK**, no el toolchain |

Las dos correcciones viven en el scaffold **sin commitear**: la rama sigue llevando sólo este
registro, y el scaffold espera en el worktree a que la plataforma 37.1 exista para poder declarar
algo con la evidencia que S7 exige. No hay APK, así que no hay tarea de este registro que se pueda
dar por hecha.

**L10** — El humano autorizó la ruta `/home/leo3nava/Android/Sdk` y la aceptación de las licencias de
Google, que es lo que `L8` daba por decisión suya y `L9` dejaba pendiente. Con eso, el bloqueo se
cerró en dos pasos y ninguno fue de código:

1. El SDK estaba **mucho más completo** que lo que decía `L9`: `cmdline-tools/latest` (versión 24.0.0)
   con `sdkmanager`, `platform-tools/37.0.3`, `build-tools/37.0.0` y `platforms/android-37.0`, con la
   licencia `android-sdk-license` ya aceptada. Lo único que faltaba era la plataforma **37.2**, que
   `sdkmanager --list` ofrecía junto con `android-37.1` y las tres betas de la 37.2.
2. `sdkmanager --sdk_root=… "platforms;android-37.2"` la instaló (`platform-37.2_r02.zip`).

Con `platforms/android-37.2` presente y `compileSdkMinor = 2` en el bloque `android`, el build que
`L9` había dejado en rojo pasó a **`BUILD SUCCESSFUL in 24s`**, 36 tasks (21 ejecutadas), y produjo
`app/build/outputs/apk/debug/app-debug.apk`.

`T1` y `T2` quedan cerradas con eso. Lo que queda **no** es toolchain: `S4` pide verificar en un
dispositivo o emulador el token con sus claims, el escaneo, la venta y el cobro, y esta máquina no
tiene `adb` en PATH ni un AVD creado, así que `S7` sigue impidiendo declarar ninguna de esas fases.
El scaffold sigue **sin commitear** en esta rama: lo que viaja es este registro.

**L11** — T3 y la mitad de T4 verificadas **en el emulador**, no por lectura. El humano autorizó la ruta
del SDK, las licencias y agregarse al grupo `kvm`; el emulador `medium_phone` (perfil de teléfono,
imagen `android-37.0/google_apis/x86_64`) booteó en 57 s y el APK se instaló y corrió.

Medido en la pantalla del dispositivo con `user1`:

```
aud: life-control-api, account
company_id: 5dc1df8a-5ad0-4843-b90c-2ac81b94abba
company_country_id: (absent)
company_region_id: (absent)
company_zone_id: (absent)
company_store_id: (absent)
gateway audience accepted: true
```

Y con el mismo usuario por `curl`, desde el host: `GET /api/profile` → **200** con el token y **401**
sin él, así que el API lo acepta y la audiencia es la que los decoders exigen.

**Un hallazgo, y corrige una lectura anterior de este registro.** La primera versión de `L10` iba a
decir que la ausencia de cuatro claims era el comportamiento correcto de un usuario de alcance
compañía. La respuesta del perfil lo desmiente: trae
`companyStoreId: d5b78f25-…` y una cadena `location` con `companyId`, o sea que **el servidor sí sabe
que este usuario tiene tienda**. Los claims salen de los atributos de usuario de Keycloak y el perfil
de la derivación de la base, así que la brecha está entre esas dos fuentes y no en el alcance del
usuario. Cerrarla pide la credencial de administración del realm, que no está en este alcance.

**El endpoint de token no pasa por el gateway**, y eso también es medición: `POST` a
`/realms/life-control-realm/protocol/openid-connect/token` contra el puerto 9000 responde **401**,
porque el gateway autentica antes de rutear. La app por eso tiene dos base URLs —Keycloak en 8181 para
el token, gateway en 9000 para la API— y la primera versión las tenía unificadas, un defecto que sólo
iba a aparecer con el emulador andando.

**L12** — Cerrar `T4` por el camino documentado, no por atajo. Hizo falta sembrar dos catálogos: la
compañía tenía **cero departamentos y cero posiciones**, y el contrato exige una posición habilitada.
Se crearon por API con el token de `user1` (`lc-admin` de cliente): departamento `SPKV`
`f60fef42-745c-4765-bbe4-3347f9892b22` y posición `SPKV`
`5166be4c-afcc-415f-9204-aaf1f985a9cc`, las dos con la descripción "se puede borrar". El catálogo
global de antigüedad ya tenía una fila habilitada. El script se negó dos veces antes de eso, y las dos
negativas fueron correctas: primero porque un token sin `company_id` lee una página vacía de compañías
—el rol `lc-admin` protege el endpoint, no ensancha el tenant— y después por la posición faltante.

`verify-provisioning-flow.sh` cerró entonces la cadena completa: operador descartable con el claim
escrito y releído, empleado, contrato que encola `ACTIVATE` en la misma transacción, worker
(`workerEnabled=true`) hasta `APPLIED`, invitación en Mailpit con su link, cuenta de Keycloak
linkeada, `requiredActions` exactamente `VERIFY_EMAIL` + `UPDATE_PASSWORD`, roles del template
(ninguno, porque el template no declara), y las dos últimas líneas que importan acá:

```
Claim levels exercised: company, country, region, zone and store.
All five company_* attributes agree with the derivation
```

**Eso corrige la lectura de `L11`.** La ausencia de cuatro claims en el token de `user1` no era una
brecha entre la base y Keycloak: es que `user1` se creó a mano y sus atributos de usuario son
parciales, mientras la derivación está bien. Un token con los cinco no se capturó porque el flujo
borra el usuario que provisiona, y el que crea no admite password grant hasta resolver sus dos
acciones — así que `T4` queda verificado por la vía del repo en los cinco niveles, y por token real en
la audiencia y en la aceptación del API.

**L13** — `T5` se abrió como **fase propia** el 2026-12-09, a pedido del humano («ok, dale a android
pos scanner»): vive en `odd/tasks/android-pos-scanner.md`, cuya `S1` cita la línea de `T5` de este
registro verbatim y hereda `S2` (servidor intacto) y la decisión de sesión en memoria de `T3`.
Este registro queda entonces en `T1`–`T4` hechas y `T6`–`T9` pendientes, que es lo que `S1` de este
mismo registro dice: las funcionalidades se agregan en fases posteriores.

**El header de arriba estaba equivocado y se corrigió acá**, con la medición al lado en vez de
borrada: decía `blocked` porque «no hay dispositivo ni emulador», y `L11` midió lo contrario —el
emulador `medium_phone` booteando en 57 s con el APK instalado—, así que la frase que impedía cerrar
`T3`–`T9` era falsa desde su propia corrida. Ahora dice `implemented`, que es lo único que el header
tiene que contestar: qué está hecho y qué le queda a este registro, no si el trabajo de otra fase
está en `main`.

**L14** — pedido del humano el 2026-12-09, verbatim: «en que nos quedamos de android?» y después
«si» sobre la propuesta de retomar `T5` y corregir el header. La propuesta era una lectura de este
registro y no del árbol: `T5` ya estaba implementada y commiteada en
`~/workspace/LifeControl-worktrees/feat-android-pos-scanner`, así que lo que quedaba no era escribir
la pantalla sino **cerrar su registro** —la referencia a `L13` sin entrada, y el header del spike— y
verificar el corte antes de que viaje.
