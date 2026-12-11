# Android POS scanner

Primera fase de producto del POS Android: la pantalla con la que el cajero escanea un artículo y la
búsqueda que lo trae del catálogo. El spike (`odd/tasks/android-pos-spike.md`) probó el camino
completo en cuatro pasos y dejó `T5`–`T9` abiertas; su `S1` dice que las funcionalidades se agregan en
fases posteriores, así que esta unidad es una fase propia y no una reescritura de ese registro. El
servidor no se toca: se consume el endpoint que ya existe.

**Status**: implemented — the scanning screen, the store resolution and the rule that refuses to pick
one row for the operator are the branch's content, with the JVM unit tests that fix them and the CI
step that runs them. Nothing is deferred.
**Created**: 2026-12-09 · **Risk**: item 5 — adds two third-party dependencies (CameraX, ML Kit) to the
module and a step to its component workflow.

## Specs

**S1 — la pantalla de escaneo, con la herramienta que la fase ya eligió.** `T5` de
`odd/tasks/android-pos-spike.md`, verbatim: «Pantalla de escaneo (CameraX + ML Kit) y búsqueda de
variante sobre el endpoint existente; medir si la ambigüedad del `LIKE` obliga a un endpoint exacto.»
CameraX para el preview y el análisis, ML Kit para decodificar el código.

**S2 — el servidor no se toca.** `S2` del spike, verbatim: «El servidor no se toca en esta unidad. Ni
migración, ni endpoint nuevo, ni cambio en `docker/scripts/keycloak-setup.sh`, ni en
`keycloak-setup.sh` de roles. Si el spike descubre que falta algo del lado servidor, se anota como
hallazgo y se resuelve en la fase siguiente.» La búsqueda usa `GET /api/product-variants/search?q=&storeId=`
(`ProductVariantSearchController.java:32-39`, roles `lc-admin` y `lc-sales`), que ya existe.

**S3 — la ambigüedad se mide, no se esconde.** La consulta del servidor matchea el código de barras por
igualdad **y** por `LIKE %q%` sobre código, SKU, nombre de variante y nombre de producto
(`ProductVariantRepository.java:325-330`), así que un escaneo puede volver con varias filas. La app
**nunca** elige una fila por su cuenta: si exactamente una fila tiene el código escaneado, ese es el
resultado; en cualquier otro caso —cero exactos con una o varias candidatas, o más de un exacto— la
pantalla muestra las candidatas y dice por qué. El hallazgo que decide si hace falta un endpoint exacto
se anota acá con la medición.

**S4 — la tienda sale de donde el servidor dice, y si no hay, se dice.** La búsqueda exige `storeId`.
La app lo toma del claim `company_store_id` del token; cuando el claim falta o trae varios valores —el
caso medido en el spike, `L11`— resuelve la tienda con `GET /api/profile`, cuyo `companyStoreId` es un
valor **resuelto** por el servidor (`ProfileResponse.java:10`), en vez de pedirle al operador que pegue
un UUID. Si ninguna de las dos fuentes da una tienda, la pantalla lo dice y no busca.

**S5 — la sesión sigue viviendo en memoria.** Sin persistencia de token, igual que `T3` del spike: un
token guardado es una decisión propia y no entra en esta fase.

**S6 — la verificación que esta fase acepta.** La regla de selección de `S3` y la resolución de tienda
de `S4` son funciones puras y tienen tests JVM que las fijan (`./gradlew :app:testDebugUnitTest`). El
workflow del componente corre esos tests además de `assembleDebug` y `lintDebug`, para que un test en
rojo no mergee por existir. La pantalla se verifica corriéndola en el emulador del spike; el preview de
la cámara y la entrada manual son dos caminos distintos y se reportan por separado.

## Tasks

| ID | Specs | Task | Evidence |
| --- | --- | --- | --- |
| T1 | S1 | Catálogo de versiones y dependencias del módulo: CameraX (core, camera2, lifecycle, view) y ML Kit barcode-scanning, más el source set de tests | `gradle/libs.versions.toml`, `app/build.gradle.kts` |
| T2 | S3, S6 | La regla de selección y la de tienda, **test-first**: JUnit en rojo primero, después la implementación | `app/src/test/kotlin/com/lifecontrol/android/` |
| T3 | S2, S4 | El cliente autenticado: búsqueda y perfil sobre el gateway con `Authorization: Bearer`, y la tienda resuelta claim → perfil | `data/ProductVariantApi.kt`, `data/ScanRepository.kt` |
| T4 | S1, S4 | La pantalla: preview de CameraX, análisis con ML Kit, entrada manual, permiso de cámara y panel de resultado | `ui/ScannerScreen.kt`, `MainActivity.kt` |
| T5 | S6 | El test corre en CI, y la suite de wiring lo afirma para que no desaparezca en silencio | `.github/workflows/android-ci.yml`, `.github/scripts/tests/android-ci-wiring.test.sh` |
| T6 | S3, S6 | Verificación corriendo el APK en el emulador, con la ambigüedad medida y los hallazgos de servidor anotados | this record |

## Log

**L1** — pedido original, verbatim: «ok, dale a android pos scanner»

**L2** — la fase está definida por `T5` de `odd/tasks/android-pos-spike.md` y no por una decisión
nueva: el humano autorizó el siguiente paso que el registro anterior ya tenía escrito. De ese registro
se hereda `S2` (servidor intacto), citada verbatim arriba, y la decisión de `T3` de que el token vive
en memoria (`LoginRepository.kt`, «persisting it is not part of the spike»), que esta fase mantiene en
`S5` en vez de abrirla.

**L3** — la regla de `S3` y la de `S4` se escribieron **test-first**: 14 tests en rojo por compilación
(`Unresolved reference 'VariantRow'` y después `Unresolved reference 'INCOMPLETE_PAGE'`), y verde con
`./gradlew :app:testDebugUnitTest` — 8 casos de selección y 6 de tienda, `failures="0" errors="0"`.

**L4** — el camino de búsqueda medido contra el stack de dev, con token real de `user1` (password grant
del cliente público, `HTTP 200`) y la tienda que el perfil resuelve:

| `q` | filas | filas con `barCode == q` |
| --- | --- | --- |
| `1212323323` | 1 | **1** |
| `2123` | 1 | 0 |
| `12` | 1 | 0 |
| `1` | 1 | 0 |
| `martillo` | 1 | 0 |

`q=2123` devuelve la fila cuyo código es `1212323323`: el `LIKE` del servidor matchea el código por
subcadena, así que un escaneo corto trae filas cuyo código **no** es el escaneado. Con un solo artículo
en la tienda la ambigüedad de varias filas no es reproducible en dev (barrido de letras `o e i u s r n
t l c d p m g b f h j k q v w x y z`: 0 o 1 fila cada una), así que esa rama queda fijada por los tests
y no por el dispositivo — el límite va dicho.

**L5** — hallazgos del servidor, para `T9` de `odd/tasks/android-pos-spike.md`. Ninguno se toca acá
(`S2`):

1. **No hay búsqueda por igualdad.** `ProductVariantRepository.java:325-330` matchea `q` por igualdad
   **y** por `LIKE %q%` sobre código, sku, nombre de variante y nombre de producto, y no hay parámetro
   para pedir sólo la igualdad. El cliente no puede preguntar «dame el código»: tiene que clasificar, y
   lo hace en `BarcodeResolution`. Un parámetro `barCode=` exacto eliminaría las dos mitades de L6.
2. **La única señal de truncamiento es `totalElements`.** `ProductVariantSearchController.java:32-39`
   devuelve un `Page` de Spring con `size` 20 por default, y nada dice si la coincidencia por código
   quedó completa. Por eso la app compara `totalElements` con las filas leídas y, cuando no alcanza,
   responde `INCOMPLETE_PAGE` en vez de «no existe»: el artículo puede estar en una página que no leyó.
3. **`user1` no tiene fila de empleado pero sí tienda preferida**: `assignedStores: null` («la
   restricción no existe para él») con `companyStoreId` resuelto a la tienda `Zacatecas`
   (`d5b78f25-…`), y el token sigue sin los cuatro claims que `L11` del spike ya había medido. No es un
   defecto: es la razón por la que `S4` no puede depender sólo del claim.

**L6** — la unidad mide **863 líneas authored** en el primer corte (código y tests del módulo), **34**
del corte de CI y unas pocas de este registro. Los cortes son tres, por conducta: la pantalla con sus
dos reglas, el paso de CI que corre los tests, y el registro. El primero pasa el presupuesto de review
de ~400 líneas: no se parte en PRs encadenados porque es **una** conducta (la pantalla y las dos reglas
que la sostienen) y partirla dejaría un PR que no compila nada útil solo — queda dicho para que la
revisión se planifique, no se descubra.

**L7** — verificación **corriendo el APK** en el emulador `medium_phone` (`android-16`,
`sdk_gphone64_x86_64`), arrancado con `sg kvm -c "… -no-window -no-audio -gpu swiftshader_indirect"`:
boot en **53 s**, `adb install -r` del APK de 45 MB, login `user1`/`user1` por el password grant y la
pantalla de escaneo. Lo que se leyó en pantalla, verbatim:

- `Store d5b78f25-049e-4dd7-bcb8-86e6087928b6 (resolved by /api/profile)`, con `company_store_id:
  (absent)` en el token: la rama de respaldo de `S4` es la que corrió, y es la única fuente para un
  usuario con los atributos parciales que `L11` del spike midió.
- entrada manual `1212323323` → **`Exact match`** y una tarjeta `Martillo · Martillo`,
  `barcode 1212323323 · sku 23243434`, `list price 100.0000 · stock 96.0000`.
- entrada manual `2123` → **`Choose the article`** con el mensaje en rojo «1 candidates match "2123",
  but none carries it as its barcode — the search matches by substring too.» y la misma fila.
- `zzzzzz` → `No article in this store matches "zzzzzz".`

El preview de la cámara **sí** renderiza en el emulador headless (logcat: `CameraDeviceClient … Opened`,
`CXCP: GraphStarted`, `ImageAnalysis onSuggestedStreamSpecUpdated 640x480`, y ML Kit elige el modelo
local: `DynamiteModule: Selected local version of com.google.mlkit.dynamite.barcode`). Lo que **no** se
observó es la **decodificación** de un código: el scene virtual del AVD no tiene ningún código de barras
al que apuntar, así que esa mitad queda UNOBSERVED y va dicha así en vez de contada como verificada.

**Dos defectos que sólo aparecieron al correrlo**, y uno se arregló:

1. **El preview se componía fuera de su slot y tapaba la línea de tienda.** Con la cámara concedida la
   superficie pintaba desde y≈149 mientras el nodo declaraba `[42,474][1038,1157]`, así que cubría
   `Store …` y `Session facts` (presentes y tocables, pero invisibles). `PreviewView` usa por default la
   implementación sobre `SurfaceView`, que compone en su propia capa e ignora el slot del `AndroidView`;
   se pasa a `COMPATIBLE`, la que va sobre `TextureView` y respeta los bounds. Es un defecto del cliente
   y no del emulador: el nodo y la superficie de un `SurfaceView` no pueden discrepar en un dispositivo
   real sin que se vea igual.
2. **Las tarjetas imprimen el decimal crudo del servidor** (`100.0000`, no `100.0`). No se toca: la
   pantalla muestra el string que el servidor mandó y no lo re-formatea, que es la misma decisión que
   impide que el cliente sume plata. Se anota para la fase del ticket, donde el formato es el tema.

**L8** — el corte se re-verificó al retomarlo, con `ANDROID_HOME=/home/leo3nava/Android/Sdk`
(`local.properties` no viaja: está gitignoreado y `L9` del spike ya había visto que declararlo no
alcanza en un clon nuevo). `:app:testDebugUnitTest --rerun` —forzado, porque la primera corrida volvió
`UP-TO-DATE` y un `UP-TO-DATE` no prueba que los tests pasen— ejecutó **17** tests: **11** de
`BarcodeResolutionTest` y **6** de `StoreSelectorTest`, `failures="0" errors="0"`. `:app:assembleDebug`
y `:app:lintDebug`: **`BUILD SUCCESSFUL`**.

Las suites del repo que este corte toca: `android-ci-wiring.test.sh` **14 passed, 0 failed** (incluye
las tres aserciones nuevas del paso de tests y su sonda que le quita el paso),
`odd-status-headers.test.sh` **78 passed, 0 failed** sobre **212** registros y `odd-citations.test.sh`
**29 passed, 0 failed** sobre 1485 citas.

**1090 líneas authored en 4 commits** desde `origin/main`: la pantalla con sus dos reglas, el paso de
CI, el arreglo del `PreviewView` que encontró `L7` y este registro. Es **un** PR y no una cadena, por
la razón de `L6`: es una conducta, y partirla deja un PR que no compila nada útil solo.

**Lo que este corte NO prueba, dicho en vez de contado como verde:** la **decodificación** de un código
de barras nunca se observó —el scene virtual del AVD no tiene ninguno al que apuntar, `L7`— y **CI
nunca corrió para esta rama**, porque las tres primeras versiones del trabajo están locales: los 17
tests y el lint de arriba son de esta máquina, y el paso de CI que los corre en `ubuntu-latest` es
justamente lo que el primer push va a medir.

**L9** — el primer run de CI sobre este código, que es la mitad que `L8` dejaba sin medir: **cuatro
checks verdes** en PR #1093. `Android CI / Build` —el job que ahora corre `assembleDebug`,
`lintDebug` **y** `testDebugUnitTest`— **3m38s** (run `48102991910`, job `147607036600`) sobre
`ubuntu-latest`, o sea que el `packages: 'platforms;android-37.2 build-tools;37.0.0'` del workflow
alcanza para compilar, lintear y correr los 17 tests fuera de esta máquina; `Shell & Artifact
Integrity` **53s** (run `48102991745`), que es el que levanta `android-ci-wiring.test.sh` y la suite
entera de `.github/scripts/tests/`; y el `PR Label Guard` con sus dos checks, `A linked, approved
issue` **16s** y `Exactly one type:* label` **1m02s** (run `48102991909`).

Sigue **UNOBSERVED** sólo la decodificación de un código de barras real, por la razón de `L7`: el
scene virtual del AVD no tiene ninguno al que apuntar. Eso no lo puede cerrar CI, así que va dicho
como límite del corte y no como pendiente de un push.
