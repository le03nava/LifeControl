# Android POS cart

Segunda fase de producto del POS Android: el carrito. La pantalla de escaneo ya está en `main`
(`odd/tasks/android-pos-scanner.md`), así que esta unidad toma el artículo que esa pantalla resolvió y
lo convierte en una venta cobrada — `POST /api/sales-orders`, `POST /{id}/items` y
`PATCH /{id}/charge`. Es la fase `T6` del spike (`odd/tasks/android-pos-spike.md`), que la deja
abierta como `S4c`. El servidor no se toca: se consumen endpoints que ya existen.

**Created**: 2026-12-09 · **Risk**: none — no toca servidor, contratos compartidos ni dependencias: los
tres endpoints y las librerías (Retrofit, Gson) ya existen en el módulo. Escribe una venta real en la
base de **dev**, que es un dataset descartable y no una migración.

**Status**: implemented — el carrito existe, en cinco slices encadenados, y se verificó
corriendo el APK en el emulador `medium_phone` contra el stack de dev, donde **dos ventas** quedaron
cobradas y leídas de vuelta del servidor (no de la pantalla): `SO-202612-00003` con una línea y total
`108.0`, y `SO-202612-00004` con dos líneas en el mismo documento y total `216.0`, las dos `COMPLETED`
en `MXN`. **Lo que no queda cerrado y por qué**: la pantalla y `CartState` no tienen test unitario (el
classpath de test del módulo es `junit` solo, y agregar `compose-ui-test` o un mock HTTP es una
unidad aparte); el filtro de medios retirados de `S8` no se pudo observar en vivo porque el catálogo de
dev no tiene ninguno retirado — lo cubren los cinco tests de `PaymentMethods`; y quedan dos hallazgos
del lado servidor anotados en `L9`, que esta unidad no toca (`S3`).

## Specs

**S1 — la fase que sigue, verbatim de la fila `T6` del spike.** «Carrito: `POST /api/sales-orders`,
`POST /{id}/items`, `PATCH /{id}/charge` con la lista de pagos que suma el total exacto.»

**S2 — el objetivo verificable, verbatim de `S4` del spike del que `T6` cuelga.** «(c) se crea una
venta, se cargan líneas y se cobra con `PATCH /api/sales-orders/{id}/charge`.»

**S3 — el servidor no se toca, verbatim de `S2` del spike.** «El servidor no se toca en esta unidad. Ni
migración, ni endpoint nuevo, ni cambio en `docker/scripts/keycloak-setup.sh`, ni en `keycloak-setup.sh`
de roles. Si el spike descubre que falta algo del lado servidor, se anota como hallazgo y se resuelve en
la fase siguiente.»

**S4 — la app nunca re-suma, verbatim de `S6` del spike.** «`subtotal`, `taxTotal`,
`roundingAdjustment` y `totalAmount` se imprimen tal como llegan en `SalesOrderResponse`. La app
**nunca re-suma**: es la regla que el frontend Angular ya respeta y que `roundingAdjustment` existe para
hacer posible.»

**S5 — nada se declara funcionando sin correrlo, verbatim de `S7` del spike.** «Nada se declara
funcionando sin compilarlo y correrlo. Un build verde o una afirmación leída en el código no reemplazan
la corrida en dispositivo. Si el toolchain falta, el estado es `blocked`.»

**S6 — el cobro suma el total exacto, y el mensaje del servidor es el contrato.** El servidor exige que
la suma de `payments[].amount` sea **exactamente** `totalAmount` (`compareTo == 0`,
`SalesOrderService.java:704`) y rechaza con **409** el mensaje: «Cannot charge sales order <id>: its
payments add up to <sum>, and the document's total is <total>. A charge's payments apply to the sale, so
they add up to the document's total exactly — a sum below it leaves the document unpaid, and a sum above
it would record money the document does not cost (ADR-0002 M3). What the customer handed over is the
payment's tender, not its amount.» La app **no manda un cobro que no cierre**: calcula el saldo contra
el `totalAmount` del servidor y no deja cobrar mientras la suma no sea exacta.

**S7 — el precio lo manda el cliente, desde la fila que el servidor devolvió.** `SalesOrderItemRequest`
exige `productVariantId`, `quantity` y `listPrice` (`SalesOrderItemRequest.java:9-25`) y el servidor
**copia** ese `listPrice` en la fila y deriva el resto en la base (`SalesOrderService.java:819-840`). La
app toma el `listPrice` de la variante que la búsqueda devolvió y no inventa ni recalcula precio; una
fila sin precio no se puede agregar y la pantalla lo dice.

**S8 — el catálogo de medios de pago es global y trae retirados.** `GET /api/payment-methods` responde
cualquier principal autenticado, sin filtro de compañía y **sin filtrar `enabled`**
(`PaymentMethodService.java:34`), así que el carrito ofrece sólo los habilitados y nunca deja elegir un
medio retirado.

**S9 — la orden se crea cuando hay algo que cobrar.** Una orden sin líneas suma cero y el servidor la
rechaza al cobrar («there is nothing to pay», `SalesOrderEmptyChargeException.java:27-32`), así que el
alta es **perezosa**: la primera línea abre el documento y las siguientes se agregan a él. Un carrito
vacío no deja orden huérfana en la base.

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S6, S7, S8 | Las reglas puras, **test-first**: money exacta sin `Double`, el plan de pagos que cierra el `totalAmount` del servidor, el filtro de medios habilitados y la línea armada desde la fila escaneada | `#1097` · `app/src/test/kotlin/com/lifecontrol/android/cart/` |
| T2 | S1, S9 | `SalesOrderApi`, `PaymentMethodApi` y `CartRepository`: alta perezosa, alta de línea, cobro y el mapeo de errores HTTP a mensajes accionables | `#1098` + `#1099` · `data/SalesOrderApi.kt`, `data/PaymentMethodApi.kt`, `data/CartRepository.kt` |
| T3 | S1, S2, S4 | `CartScreen` y el cableado: «Add to cart» desde el resultado exacto del escaneo, totales del servidor en pantalla y el cobro | `#1100` + `#1101` · `ui/CartScreen.kt`, `ui/ScannerScreen.kt`, `MainActivity.kt` |
| T4 | S5 | Verificación corriendo el APK en el emulador contra el stack de dev: venta creada, línea cargada y documento cobrado | `L9` · `SO-202612-00003` y `SO-202612-00004` leídas del API |
| T5 | — | El header con su veredicto y la evidencia final del registro | this record |

## Log

**L1** — pedido original, verbatim: «si dale a t6 y limpieza».

**L2** — «t6» es la fila `T6` de `odd/tasks/android-pos-spike.md`, y «limpieza» es el cierre del
worktree de la fase anterior (`~/workspace/LifeControl-worktrees/feat-android-pos-scanner`, ya mergeada
en `0b8c78c6`): `git worktree remove` + `git worktree prune`, con la rama intacta en el remoto como las
unidades anteriores.

**L3** — el contrato que la app tiene que respetar se leyó del código, no se adivinó: `POST
/api/sales-orders` sólo exige `companyStoreId` (`SalesOrderRequest.java:21-25`) y responde **201** con
`status = "DRAFT"`; `POST /{id}/items` exige `productVariantId`, `quantity` y `listPrice`
(`SalesOrderItemRequest.java:9-25`); `PATCH /{id}/charge` recibe `payments[].paymentMethodId` + `amount`
y compara la suma contra el total con `compareTo == 0` (`SalesOrderService.java:704`). Dos consecuencias
para el cliente, y son las que ordenan las tareas: el precio viaja **desde** la fila que el servidor
devolvió (`S7`) y el cobro se arma contra el `totalAmount` del servidor, nunca contra una suma propia
(`S6`). Además `spring.jackson.deserialization.fail-on-unknown-properties=true`
(`application.properties:69`), así que un campo de más en el cuerpo es **400**: los DTO de request
declaran sólo lo que el servidor acepta.

**L4** — `T1` cerrada **test-first**: los tres archivos de test se escribieron antes que las reglas y la
primera corrida falló **por compilación** (`Unresolved reference 'CartLines'`, `'payments'`), que es el
rojo real de esta fase; con las reglas implementadas, `:app:testDebugUnitTest --rerun` ejecutó **39**
tests con `failures="0" errors="0"`: **6** de `CartLinesTest`, **5** de `PaymentMethodsTest`, **11** de
`PaymentPlannerTest` y los **17** que el escaneo ya tenía. Dos de esos tests son los que valen por la
mitad de la regla: `0.1 + 0.2` cierra `0.3` (con `Double` sería `0.30000000000000004` y la app rechazaría
un cobro que el servidor acepta) y `180` cierra `180.0000` (el servidor compara con `compareTo`).

**L5** — el primer intento de `T2` **se colgó 30 minutos** y se perdió: el subagente arrancó con el
anchor como`cwd` porque el handoff nombró el worktree sólo en el texto, y al escribir en
`life-control-app-android/` —que desde el anchor es una ruta de **fuera** de su worktree de sesión— quedó
esperando una autorización interactiva que un subagente no puede contestar. Dejó escrito
`cart/ServerErrorsTest.kt` (el rojo de `S1`, con la forma exacta del contrato de errores) y nada más. Se
relanzó con `workspace_root` apuntando al worktree, así que su `cwd` es el worktree y no hay ruta de
fuera; el handoff ahora también le dice que si alguna tool le pide acceso afuera, **pare y reporte** en
vez de esperar.

**L6** — `T2` cerrada, y con la mitad que la hace verificable: los nombres de campo no se adivinaron, se
leyeron por `path:line` de los DTO Java, porque el servidor corre con
`fail-on-unknown-properties=true` (`application.properties:69`) y un campo de request que no existe es un
**400**, mientras que un campo de response inventado es un `null` silencioso. Request de la orden:
`companyStoreId` (`SalesOrderRequest.java:19`) es el único que viaja; `customerId` y `shiftId` se omiten
cuando no están (Gson no serializa `null`) y `items` se declara pero **no** se manda, porque las líneas
van por su propio sub-recurso. Request de la línea: `productVariantId` (`:10`), `quantity` (`:14`),
`listPrice` (`:18`) y `discountApplied` (`:20`, enviado como `0`); `id` y `promotionId` no. Cobro:
`payments[].paymentMethodId` (`SalePaymentRequest.java:42`) y `amount` (`:47`), sin `tenderedAmount` ni
`changeAmount` — un pago sin tender lo acepta el servidor (`SalesOrderService.java:638-641`). Response:
`id`, `orderNumber`, `status`, `currency`, `subtotal`, `discountTotal`, `taxTotal`, `roundingAdjustment`,
`totalAmount` e `items` (`SalesOrderResponse.java:54-74`), y de la línea `finalPrice`, `subtotal`,
`taxAmount` y `productVariantName` (`SalesOrderItemResponse.java:43-56`). Todo dinero es `BigDecimal`.

`ServerErrors` se escribió **test-first**: la primera corrida falló en `:app:compileDebugUnitTestKotlin`
con **13** `Unresolved reference 'ServerErrors'` —el rojo por símbolo faltante, antes de que corriera una
sola aserción— y quedó verde con 8 casos. La verificación completa: `:app:testDebugUnitTest --rerun`
**47** tests, `failures="0" errors="0"` (6 `CartLinesTest`, 5 `PaymentMethodsTest`, 11
`PaymentPlannerTest`, **8** `ServerErrorsTest`, 11 `BarcodeResolutionTest`, 6 `StoreSelectorTest`);
`:app:assembleDebug` y `:app:lintDebug` (el gate de
`.github/workflows/android-ci.yml:64`) `BUILD SUCCESSFUL` los dos.

**Lo que este corte NO prueba, dicho en vez de contado como verde**: los tres archivos de datos —alta,
línea, cobro y métodos de pago— se compilan y se ensamblan, pero **no tienen test unitario**. Probarlos
pediría un mock HTTP y `okhttp mockwebserver` no es una dependencia del módulo, y agregarla no era de
esta tarea; su verificación es la corrida real de `T4`. Y queda una ventana declarada de `S9`: entre el
alta exitosa y un `POST /{id}/items` rechazado, la base conserva un documento `DRAFT` sin líneas. No se
borra, porque el camino de reintento reusa ese mismo documento (el carrito conserva su id) y sólo es
huérfano si el operador lo abandona; el mensaje lo dice. `T7`/`T8` no lo heredan como deuda: no hay
purga de borradores en el servidor y agregarla sería una unidad propia.

**L7** — los cortes de `T1` y `T2` quedaron en **tres commits** en `feat/android-pos-cart`, porque 1.046
líneas authored en un solo commit no son una unidad revisable: el primero (patch-id `cdae248eef2e8db9b038e4fa23349e65768ef82f`, PR `#1097`) = las reglas puras y sus
tres tests (451 líneas, `T1`); el segundo (patch-id `0ae1f35095fbfaa627561f3465b5fb178570c520`,
`#1098`) = `ServerErrors` + su test (182, la mitad de `T2` que se lee sola); el tercero (patch-id
`187b6ccd02df7015b59b2eee317d7910bdaeaa75`, `#1099`) = `SalesOrderApi` + `PaymentMethodApi` +
`CartRepository` (413, el resto de `T2`). El orden no
es cosmético: las únicas referencias cruzadas van **de datos hacia reglas** (`CartRepository` importa
`cart.*`, `SalesOrderApi` importa `PlannedPayment`), así que los dos primeros commits compilan solos y
ninguno deja un `cart/` colgado de `data/`. La verificación se observó **antes** de commitear, la misma
que `L6` dejó verde: `:app:testDebugUnitTest --rerun` **47** tests, `failures="0" errors="0"`, y
`:app:assembleDebug` + `:app:lintDebug` `BUILD SUCCESSFUL` (corridos con `ANDROID_HOME`, sin escribir
`local.properties` en el worktree).

Este registro **no** viaja en los tres cortes: su párrafo `**Status**:` recién se puede escribir con un
veredicto verdadero en `T5`, y un header que abra con `implemented` hoy afirmaría `T3`–`T5`. Se commitea
en el cierre de la misma rama, o sea en el mismo PR.

**L8** — `T3` cerrada en dos commits: el primero (patch-id `0b25c16cccbeb4e03a921a20b5e359cd44fec4fb`, PR
`#1100`) = `ui/CartScreen.kt` (502 líneas, el estado del carrito y la pantalla); el segundo (patch-id
`a2969dcd91ca8c2db220c61c972e5a11e5f5a12e`, `#1101`) = el cableado de `ui/ScannerScreen.kt` +
`MainActivity.kt` (121). Se cortó así y no en
uno porque 623 líneas no son una unidad revisable, y el corte además **compila en las dos mitades**: la
pantalla nueva no nombra al escáner, y el escáner sólo toca `CartState` en el segundo commit. La
verificación es la del padre, no la del worker: `:app:testDebugUnitTest --rerun` **47** tests
`failures="0" errors="0"`, `:app:assembleDebug` y `:app:lintDebug` `BUILD SUCCESSFUL`, con los XML de test
regenerados en la corrida. Tres controles propios sobre lo que más fácil se miente solo: `CartScreen.kt` no
tiene **ninguna** operación aritmética sobre las cuatro cifras del documento ni un `Double` (S4), el botón
de cobro depende de `PaymentPlanner.plan(order.totalAmount, …) is ChargePlan.Ready` (S6), y el único
camino que crea documento es `repository.addFirstLine` en `CartScreen.kt:127`, con `addLine(session,
orderId, …)` para el resto (S9).

**Lo que `T3` no prueba, dicho en vez de contado como verde**: ni la pantalla ni `CartState` tienen test.
El classpath de test del módulo es `junit` solo (`app/build.gradle.kts:73`), así que un test de Compose o
una llamada `suspend` a `CartRepository` pide una dependencia nueva, que esta tarea prohíbe; lo que la
pantalla aplica son las reglas de `T1`, que sí están cubiertas, y el resto lo cierra `T4`. Queda además
una ventana ya declarada: un alta cuya primera línea se rechaza deja un `DRAFT` sin líneas, que el
reintento reusa.

**L9** — `T4` corrió el APK en el emulador `medium_phone` (headless, `-camera-back virtualscene`) contra
el stack de dev levantado con `deploy.sh dev up`: `[SUCCESS] Every running application image was built
from HEAD (0b8c78c68755)` y `[SUCCESS] Realm mints the audience the running decoders require`. El camino
fue la **entrada manual** de `1212323323` —el escaneo por cámara sigue sin poder decodificar en el scene
virtual del AVD, `L7` del registro anterior—, que resolvió `Exact match · Martillo · Martillo`,
`list price 100.0000`, y de ahí «Add to cart». Cada paso se leyó del árbol de accesibilidad
(`uiautomator dump`), no de una captura interpretada.

La evidencia no es lo que la pantalla afirma:

- `SO-202612-00003`: `Cart (0)` → un `Add to cart` → `Cart (1)`; la pantalla mostró `subtotal 100.0000`,
  `tax 8.0000`, `rounding 0.0000`, `total 108.0000` y `status ACTIVE`; el cobro se hizo con `108.0000` en
  `Efectivo` y la pantalla pasó a `Charged · is COMPLETED`. **Leído del API**:
  `status COMPLETED · MXN · subtotal 100.0 · tax 8.0 · total 108.0`, una línea `Martillo qty 1.0
  listPrice 100.0 finalPrice 108.0 tax 8.0` y una fila de pago `amount 108.0 · direction CHARGE`.
- `SO-202612-00004`: dos `Add to cart` seguidos contestaron «...to the sale SO-202612-00004, which now
  holds 1 line(s)» y «...which now holds 2 line(s)» — **el mismo documento**, que es `S9`. Cobrada con
  `216.0000`, y del API: `COMPLETED · subtotal 200.0 · tax 16.0 · total 216.0 · lines 2`.

`S6` se midió **también por el lado que rechaza**: con `100` cargado sobre un total de `108.0000` la nota
decía «8.0000 is still missing» y tocar `Charge` no hizo nada — ni panel `Charged`, ni documento cobrado,
un cobro que el servidor habría contestado con **409**. Después de cargar `108.0000` la nota pasó a «The
payments add up to the document's total exactly» y el botón a `Charge 108.0000 MXN`.

**Dos hallazgos del servidor, anotados y no tocados** (`S3`): (1) el `totalAmount` **cambia de escala**
al cobrar — la pantalla imprimió `108.0000` antes del cobro y `108.00` después, y el API responde
`108.0`, así que el mismo importe viaja con otro `scale` en el camino del `PATCH …/charge`; la app lo
imprime como llega y no lo corrige. (2) La orden pasa a `status ACTIVE` en cuanto tiene líneas, aunque el
alta contestó `DRAFT` (`L3`): el alta perezosa nunca ve `DRAFT` porque la primera línea lo mueve.

**Lo que la corrida no prueba, dicho en vez de contado como verde**: el catálogo de medios de pago de dev
tiene cuatro métodos y **ninguno retirado**, así que `S8` no se pudo ver rechazando una fila `enabled =
false` — eso lo cubren los cinco tests de `PaymentMethods`; y la cámara no decodificó ningún código, así
que el camino verificado es la entrada manual igual que en la fase anterior. El carrito de dos líneas
quedó cobrado, no abandonado: dev no gana un documento huérfano por esta corrida.

**L10** — entrega, 2026-12-10. La cadena se cortó en **cinco** slices porque 1.893 líneas authored
no entran en el presupuesto de ~400 por PR, y cada corte se lee solo:  reglas puras (451 líneas,
base `main`),  mapeo de errores (182, base la anterior),  capa de datos (413), 
pantalla del carrito (502),  cableado del escaneo + este registro (341). Las ramas son
`feat/android-pos-cart-{rules,errors,data,screen,wiring}`, cada una desde la anterior, y el orden de
merge es el de esa lista: los cuatro primeros slices llevan `Refs #1096` con su declaración
`Part of a chain: #1096` y se retargetean a `main` antes de mergear, y sólo el último lleva
`Closes #1096`. La cadena existe contra el issue **#1096**, aprobado con `status:approved` por
instrucción explícita del humano, y el parámetro del repositorio que cierra PRs hijos
(`delete_branch_on_merge`) está en **false**, así que mergear un padre no puede cerrar un hijo.
