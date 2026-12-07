# Android POS spike

Spike de una app Android nativa para el punto de venta de mostrador: login, escaneo de código de
barras, venta y cobro, contra el API **sin modificar**. Es la primera fase de una serie; las demás
fases se abren cuando esta cierre.

**Status**: blocked — el scaffold existe y el toolchain también, así que lo que falta no es "tener
Android SDK": la plataforma instalada es la **36** y las dependencias resueltas exigen **`compileSdk`
≥ 37.1**, que hay que instalar con `sdkmanager`. Ninguna tarea de este registro se puede dar por hecha
hasta que exista, y todas las demás esperan detrás de esa. Medido el 2026-12-09 con tres corridas de
`./gradlew :app:assembleDebug` (`L9`); la versión anterior de este párrafo afirmaba que no había
código y que faltaba el SDK entero, y las dos cosas eran falsas.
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
| T1 | S7 | Instalar la plataforma de SDK **≥ 37.1** (el resto del toolchain ya está). Bloqueante de todo lo demás. | medido `L9`: JDK 21.0.13, Gradle 9.2.1, `gradlew` ejecutable y `sdk.dir=/home/leo3nava/Android/Sdk` presentes; `assembleDebug` llega a ejecutar 19 tasks y falla pidiendo `compileSdk >= 37.1` |
| T2 | S1, S2 | Crear el módulo hermano `life-control-app-android/` (Gradle + Kotlin DSL + Compose) que ensamble un APK. | scaffold escrito (30 archivos, sin trackear en `feat/android-pos-spike`): manifest, `MainActivity.kt`, `build.gradle.kts`, catálogo de versiones con AGP 9.5.3 / Kotlin 2.5.0, Compose. Dos correcciones aplicadas y medidas en `L9` (plugin `kotlin-android` fuera, `compileSdk` 36 → 37). Pendiente: `assembleDebug` verde |
| T3 | S3 | Obtener token por password grant contra `life-control-client` y armarlo en un cliente HTTP (Retrofit) apuntado al **gateway**, no al API directo. | pendiente |
| T4 | S4a | Verificar en el token emitido la audiencia `life-control-api` y los cinco claims `company_*`, y que el API acepte una llamada con él. | pendiente |
| T5 | S4b | Pantalla de escaneo (CameraX + ML Kit) y búsqueda de variante sobre el endpoint existente; medir si la ambigüedad del `LIKE` obliga a un endpoint exacto. | pendiente |
| T6 | S4c | Carrito: `POST /api/sales-orders`, `POST /{id}/items`, `PATCH /{id}/charge` con la lista de pagos que suma el total exacto. | pendiente |
| T7 | S6 | Ticket compuesto en la app desde `SalesOrderResponse`, sin re-sumar. | pendiente |
| T8 | S5 | Abrir y cerrar turno, sin conteo de caja. | pendiente |
| T9 | S2 | Registrar acá los hallazgos del servidor que el spike destape, con `path:line`. | this record |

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
