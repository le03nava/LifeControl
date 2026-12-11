package com.lifecontrol.android.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.OptIn as AndroidXOptIn
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.lifecontrol.android.cart.CartLines
import com.lifecontrol.android.cart.LineDraft
import com.lifecontrol.android.data.ScanRepository
import com.lifecontrol.android.data.Session
import com.lifecontrol.android.data.StoreResolution
import com.lifecontrol.android.data.VariantRow
import com.lifecontrol.android.scan.ScanOutcome
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.launch

private sealed interface ScanUiState {
    data object Idle : ScanUiState
    data object Searching : ScanUiState
    data class Done(val outcome: ScanOutcome) : ScanUiState
    data class Failed(val message: String) : ScanUiState
}

/**
 * The scanning screen of S1: a CameraX preview whose frames ML Kit decodes, plus a manual entry for
 * the barcode the camera cannot see — a printed label in a headless emulator is the case that makes
 * the search path verifiable without a physical device (S6).
 *
 * Three things this screen refuses to do, and each is a rule elsewhere: it does not pick a store when
 * the token does not name one ([ScanRepository.store]), it does not pick a row when the scan is
 * ambiguous (`BarcodeResolution`), and it does not add up money — the price shown is the string the
 * server sent, not a number the app recomputed.
 *
 * **Add to cart** hangs off the one outcome that decides the article, an `Exact` scan, and hands the
 * row to [CartState] (S7): the price on the line is the row's own `listPrice`, a row that carries none
 * is refused before any request is spent, and a refusal from the server is printed under the same card
 * rather than in a banner that could belong to another scan. The store the sale is opened against is
 * the one this scan was searched in (S9).
 */
@Composable
fun ScannerScreen(
    session: Session,
    cart: CartState,
    onOpenCart: () -> Unit,
    onSignOut: () -> Unit,
    repository: ScanRepository? = null,
) {
    val repo = remember { repository ?: ScanRepository.create() }
    val scope = rememberCoroutineScope()

    var store by remember { mutableStateOf<StoreResolution?>(null) }
    var state by remember { mutableStateOf<ScanUiState>(ScanUiState.Idle) }
    var manual by remember { mutableStateOf("") }
    var showFacts by remember { mutableStateOf(false) }
    // The camera keeps decoding while a result is on screen otherwise: the same label would be
    // submitted in a loop, and every iteration is a request.
    var cameraArmed by remember { mutableStateOf(true) }

    LaunchedEffect(repo, session) { store = repo.store(session) }

    val submit: (String) -> Unit = { raw ->
        if (raw.isNotBlank() && state !is ScanUiState.Searching) {
            cameraArmed = false
            state = ScanUiState.Searching
            // One scan's answer is not the next scan's: the refusal a previous row earned is cleared
            // here, not left under a card that had nothing to do with it.
            cart.clearAddMessage()
            scope.launch {
                state = repo.scan(raw, session).fold(
                    onSuccess = { ScanUiState.Done(it) },
                    onFailure = { ScanUiState.Failed(it.message ?: "the search failed") },
                )
            }
        }
    }

    // S9: the store is the one this scan was searched in, read at click time. A scan that never resolved
    // a store cannot open a sale, and `CartState.add` says so instead of creating one nowhere.
    val addToCart: (LineDraft.Ready) -> Unit = { draft ->
        val storeId = (store as? StoreResolution.Resolved)?.storeId
        scope.launch { cart.add(session, storeId, draft) }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("Scan an article", style = MaterialTheme.typography.headlineSmall)
                Text("Phase T5 · the server is not modified", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onOpenCart) {
                    Text("Cart (${cart.order?.lines()?.size ?: 0})")
                }
                TextButton(onClick = onSignOut) { Text("Sign out") }
            }
        }

        StoreLine(store)

        // The claims are one tap away instead of on the login screen: the store line above is the one
        // they are read for now, and the rest is what answers "why is the store missing".
        TextButton(onClick = { showFacts = !showFacts }) {
            Text(if (showFacts) "Hide session facts" else "Session facts")
        }
        if (showFacts) {
            session.facts.describe().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }

        CameraPreview(
            armed = cameraArmed,
            onBarcode = { code ->
                if (cameraArmed) submit(code)
            },
        )

        if (!cameraArmed) {
            TextButton(onClick = { cameraArmed = true }) { Text("Scan again") }
        }

        HorizontalDivider()

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = manual,
                onValueChange = { manual = it },
                label = { Text("Barcode or SKU") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { submit(manual) }, enabled = manual.isNotBlank()) { Text("Search") }
        }

        when (val current = state) {
            is ScanUiState.Idle -> Text(
                "Point the camera at a barcode, or type one.",
                style = MaterialTheme.typography.bodySmall,
            )
            is ScanUiState.Searching -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.height(18.dp))
                Text("Searching…", style = MaterialTheme.typography.bodySmall)
            }
            is ScanUiState.Failed -> Text(current.message, color = MaterialTheme.colorScheme.error)
            is ScanUiState.Done -> OutcomePanel(
                outcome = current.outcome,
                adding = cart.adding,
                addMessage = cart.addError ?: cart.addInfo,
                addMessageIsError = cart.addError != null,
                onAddToCart = addToCart,
            )
        }
    }
}

@Composable
private fun StoreLine(store: StoreResolution?) {
    val text = when (store) {
        null -> "Resolving the store…"
        is StoreResolution.Resolved -> when (store.source) {
            StoreResolution.Resolved.Source.TOKEN_CLAIM -> "Store ${store.storeId} (token claim)"
            StoreResolution.Resolved.Source.PROFILE -> "Store ${store.storeId} (resolved by /api/profile)"
        }
        is StoreResolution.Unresolved -> store.detail
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (store is StoreResolution.Unresolved) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
}

@Composable
private fun OutcomePanel(
    outcome: ScanOutcome,
    adding: Boolean,
    addMessage: String?,
    addMessageIsError: Boolean,
    onAddToCart: (LineDraft.Ready) -> Unit,
) {
    when (outcome) {
        is ScanOutcome.Blank -> Text("Nothing was scanned.", style = MaterialTheme.typography.bodySmall)
        is ScanOutcome.NothingFound -> Text(
            "No article in this store matches \"${outcome.query}\".",
            style = MaterialTheme.typography.bodyMedium,
        )
        is ScanOutcome.Exact -> {
            Text("Exact match", style = MaterialTheme.typography.titleSmall)
            VariantCard(outcome.row)
            // S7: only the row that decided the article can become a line, and only with its own price.
            AddToCart(
                row = outcome.row,
                adding = adding,
                message = addMessage,
                messageIsError = addMessageIsError,
                onAdd = onAddToCart,
            )
        }
        is ScanOutcome.Ambiguous -> {
            val reason = when (outcome.reason) {
                ScanOutcome.Ambiguous.Reason.SEVERAL_EXACT_MATCHES ->
                    "${outcome.rows.size} records carry the barcode \"${outcome.query}\", so the scan " +
                        "does not decide which one it is."
                ScanOutcome.Ambiguous.Reason.NO_EXACT_MATCH ->
                    "${outcome.rows.size} candidates match \"${outcome.query}\", but none carries it as " +
                        "its barcode — the search matches by substring too."
                ScanOutcome.Ambiguous.Reason.INCOMPLETE_PAGE ->
                    "More rows match \"${outcome.query}\" than the ${outcome.rows.size} this page read, and " +
                        "none of them carries it as its barcode — the article may be on a page the app " +
                        "did not read. Type more of the code."
            }
            Text("Choose the article", style = MaterialTheme.typography.titleSmall)
            Text(reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            outcome.rows.forEach { row ->
                VariantCard(row)
            }
        }
    }
}

@Composable
private fun VariantCard(row: VariantRow) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.label().ifBlank { "(unnamed variant)" }, style = MaterialTheme.typography.titleSmall)
            Text(
                "barcode ${row.barCode ?: "(none)"} · sku ${row.sku ?: "(none)"}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "list price ${row.listPrice ?: "(not listed)"} · stock ${row.stock ?: "(no position)"}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun AddToCart(
    row: VariantRow,
    adding: Boolean,
    message: String?,
    messageIsError: Boolean,
    onAdd: (LineDraft.Ready) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (val draft = CartLines.draft(row)) {
            is LineDraft.Refused -> {
                Button(onClick = {}, enabled = false) { Text("Add to cart") }
                Text(
                    draft.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            is LineDraft.Ready -> Button(onClick = { onAdd(draft) }, enabled = !adding) {
                Text(
                    if (adding) {
                        "Adding…"
                    } else {
                        "Add to cart · ${draft.listPrice.toPlainString()}"
                    },
                )
            }
        }
        if (message != null) {
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = if (messageIsError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/**
 * The camera half of S1. Frames are analysed only while [armed]; the binding is torn down on dispose so
 * the camera is released when the screen leaves composition.
 *
 * `frame.image` is `@ExperimentalGetImage` in CameraX, and the opt-in is taken here rather than
 * suppressed: the alternative API (`setAnalyzer` with a `SurfaceProxy`) is the same image, and the
 * suppression would also swallow the next experimental call in this file.
 */
@AndroidXOptIn(markerClass = [ExperimentalGetImage::class])
@Composable
private fun CameraPreview(armed: Boolean, onBarcode: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(hasCameraPermission(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
    }

    LaunchedEffect(Unit) {
        if (!granted) permission.launch(Manifest.permission.CAMERA)
    }

    if (!granted) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Camera permission is not granted, so the preview cannot run. The manual entry below " +
                    "searches all the same.",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
        }
        return
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            // Measured on the emulator before this line existed: with the default `PERFORMANCE`
            // implementation the preview is a SurfaceView, which composes in its own layer and ignores
            // the layout slot of its AndroidView — the picture painted from y≈149 while the node's bounds
            // were [42,474][1038,1157], covering the store line and the session facts above it in this
            // scrollable column. `COMPATIBLE` is the TextureView-backed mode, which honours the bounds and
            // the clipping, at the cost of one extra composite pass. Inside a scrolling screen that is the
            // trade this needs, not a preference.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val analysisExecutor: ExecutorService = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember { BarcodeScanning.getClient() }

    AndroidView(
        modifier = Modifier.fillMaxWidth().height(260.dp),
        factory = { previewView },
    )

    DisposableEffect(lifecycleOwner, previewView, armed) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)
        var bound: ProcessCameraProvider? = null

        providerFuture.addListener({
            val provider = providerFuture.get()
            bound = provider
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .apply {
                    if (armed) {
                        setAnalyzer(analysisExecutor) { frame ->
                            val mediaImage = frame.image
                            if (mediaImage == null) {
                                frame.close()
                                return@setAnalyzer
                            }
                            val image = InputImage.fromMediaImage(mediaImage, frame.imageInfo.rotationDegrees)
                            scanner.process(image)
                                .addOnSuccessListener { barcodes ->
                                    barcodes.firstNotNullOfOrNull { it.rawValue }?.let(onBarcode)
                                }
                                .addOnCompleteListener { frame.close() }
                        }
                    }
                }
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
            }
        }, mainExecutor)

        onDispose {
            bound?.unbindAll()
        }
    }

    DisposableEffect(scanner) {
        onDispose {
            scanner.close()
            analysisExecutor.shutdown()
        }
    }
}
