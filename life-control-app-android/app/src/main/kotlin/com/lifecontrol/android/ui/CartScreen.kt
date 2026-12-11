package com.lifecontrol.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.lifecontrol.android.cart.ChargePlan
import com.lifecontrol.android.cart.LineDraft
import com.lifecontrol.android.cart.PaymentEntry
import com.lifecontrol.android.cart.PaymentMethodRow
import com.lifecontrol.android.cart.PaymentPlanner
import com.lifecontrol.android.data.CartRepository
import com.lifecontrol.android.data.SalesOrderItemRow
import com.lifecontrol.android.data.SalesOrderRow
import com.lifecontrol.android.data.Session
import java.math.BigDecimal
import kotlinx.coroutines.launch

/**
 * S1/S9. The cart as one object, so it survives the two screens that share it: the scan screen adds the
 * line that opens the document, the cart screen reads the document back and charges it.
 *
 * **What it holds, and what it refuses to hold.** Only the document the server answered. There is no
 * local list of lines and no locally derived money: `subtotal`, `taxTotal`, `roundingAdjustment`,
 * `totalAmount` and every line's `finalPrice` are read from [order] exactly as they arrived (S4), and the
 * document only ever changes by being re-read after a write (`CartRepository`).
 *
 * **Why the document is lazily opened and nothing is charged by sum.** A sale with no lines adds up to
 * zero and the server refuses to charge it ("there is nothing to pay"), so the first line is the only
 * thing that creates one (S9) — a cart nobody scanned leaves no row behind. And the charge is planned by
 * [PaymentPlanner] against `order.totalAmount`, never against a total this class computed (S6).
 */
class CartState(private val repository: CartRepository = CartRepository.create()) {

    /** The sale as the server answered it, or `null` while nothing has been scanned (S9). */
    var order: SalesOrderRow? by mutableStateOf(null)
        private set

    /** A line is on the wire: the button that started it says so instead of starting a second one. */
    var adding: Boolean by mutableStateOf(false)
        private set

    /** The last add's refusal, in the server's own words when the server was the one refusing (S1). */
    var addError: String? by mutableStateOf(null)
        private set

    /** The last add's confirmation, so the operator sees the line land on the document they own. */
    var addInfo: String? by mutableStateOf(null)
        private set

    /** S8: the enabled methods the catalog answered with. Retired rows never reach this list. */
    var methods: List<PaymentMethodRow> by mutableStateOf(emptyList())
        private set

    var methodsLoading: Boolean by mutableStateOf(false)
        private set

    var methodsError: String? by mutableStateOf(null)
        private set

    /** What the operator typed, per payment method id. Blank means "this method is not being used". */
    var amounts: Map<String, String> by mutableStateOf(emptyMap())
        private set

    var charging: Boolean by mutableStateOf(false)
        private set

    /** The charge's refusal, again in the server's words — its 409 names both sums (S6). */
    var chargeError: String? by mutableStateOf(null)
        private set

    /**
     * The sale took money, so it has nothing left to charge and its lines are history: the screen shows it
     * and offers a new sale instead of another charge.
     *
     * The status is the server's, read back from the charged document (`SalesOrderService.java:461` sets
     * `COMPLETED` after the payments cover the total).
     */
    val charged: Boolean
        get() = order?.status?.equals(CHARGED_STATUS, ignoreCase = true) == true

    /** S9: the first line opens the document, the rest land on it. `null` [storeId] is only a problem for the first. */
    suspend fun add(session: Session, storeId: String?, draft: LineDraft.Ready): Boolean {
        if (adding) return false
        val current = order
        if (charged) {
            addError = "The sale ${current?.orderNumber ?: current?.id} is charged, so it takes no more " +
                "lines. Start a new sale to keep scanning."
            return false
        }
        val orderId = current?.id?.trim().orEmpty()
        val store = storeId?.trim().orEmpty()
        if (orderId.isEmpty() && store.isEmpty()) {
            addError = "The app has not resolved which store this sale belongs to, so it cannot open one " +
                "for ${draft.label}."
            return false
        }

        adding = true
        addError = null
        addInfo = null
        val result = if (orderId.isEmpty()) {
            repository.addFirstLine(session, store, draft)
        } else {
            repository.addLine(session, orderId, draft)
        }
        adding = false
        return result.fold(
            onSuccess = { document ->
                order = document
                addInfo = "Added ${draft.label} to the sale " +
                    "${document.orderNumber ?: document.id}, which now holds " +
                    "${document.lines().size} line(s). Open the cart to charge it."
                true
            },
            onFailure = { failure ->
                addError = failure.message ?: "The line was not added."
                false
            },
        )
    }

    /** Cleared when a new scan starts, so one scan's refusal is not read as the next one's answer. */
    fun clearAddMessage() {
        addError = null
        addInfo = null
    }

    /** S8: the catalog, with the retired rows already dropped by [CartRepository]. */
    suspend fun loadMethods(session: Session) {
        if (methodsLoading) return
        methodsLoading = true
        methodsError = null
        repository.paymentMethods(session).fold(
            onSuccess = { methods = it },
            onFailure = { methodsError = it.message ?: "The payment methods could not be read." },
        )
        methodsLoading = false
    }

    /** Digits and one decimal point: a payment amount is never negative and never signed. */
    fun setAmount(paymentMethodId: String, text: String) {
        val cleaned = text.filter { it.isDigit() || it == '.' }.take(MAX_AMOUNT_LENGTH)
        amounts = amounts + (paymentMethodId to cleaned)
    }

    /** Per method, the reason the typed amount cannot be planned yet — shown on that method's own row. */
    fun amountErrors(): Map<String, String> = methods.mapNotNull { method ->
        val id = method.id ?: return@mapNotNull null
        val raw = amounts[id]?.trim().orEmpty()
        if (raw.isEmpty() || raw.toBigDecimalOrNull() != null) return@mapNotNull null
        id to "\"$raw\" is not an amount, so this payment cannot be planned yet."
    }.toMap()

    /** The payments the operator stated, one per method, leaving out the unused and unreadable rows. */
    private fun entries(): List<PaymentEntry> = methods.mapNotNull { method ->
        val id = method.id ?: return@mapNotNull null
        val raw = amounts[id]?.trim().orEmpty()
        val amount = raw.toBigDecimalOrNull() ?: return@mapNotNull null
        PaymentEntry(
            paymentMethodId = id,
            methodName = method.paymentMethodName.orEmpty(),
            amount = amount,
        )
    }

    /**
     * S6: the plan against the document's own total. An amount that is not a number is a plan that cannot
     * be stated — silently dropping that row could make the remaining ones add up to the total and charge
     * a sale whose payments the operator never finished typing.
     */
    fun plan(): ChargePlan {
        val errors = amountErrors()
        if (errors.isNotEmpty()) return ChargePlan.NotSendable(errors.values.first())
        return PaymentPlanner.plan(order?.totalAmount, entries())
    }

    /** S6: only a [ChargePlan.Ready] reaches the wire, so a sum that does not close never leaves the app. */
    suspend fun charge(session: Session): Boolean {
        if (charging) return false
        val current = order ?: return false
        val orderId = current.id?.trim().orEmpty()
        if (orderId.isEmpty()) {
            chargeError = "The sale has no id, so there is nothing to send the charge to."
            return false
        }
        val ready = plan() as? ChargePlan.Ready ?: return false

        charging = true
        chargeError = null
        val accepted = repository.charge(session, orderId, ready).fold(
            onSuccess = { document ->
                order = document
                amounts = emptyMap()
                true
            },
            onFailure = { failure ->
                chargeError = failure.message ?: "The charge was refused."
                false
            },
        )
        charging = false
        return accepted
    }

    /**
     * A new sale: the document, the payments and every message about them go, so the next scan opens
     * another document (S9).
     *
     * The payment-method catalog stays: it is global, not part of a sale (`PaymentMethodService.java:34`
     * answers the whole catalog to any authenticated principal), and dropping it here would empty the
     * picker until the screen was left and entered again — `CartScreen` loads it once per screen, not per
     * document.
     */
    fun reset() {
        order = null
        adding = false
        addError = null
        addInfo = null
        amounts = emptyMap()
        charging = false
        chargeError = null
    }

    private companion object {
        const val CHARGED_STATUS = "COMPLETED"
        const val MAX_AMOUNT_LENGTH = 24
    }
}

/**
 * S2/S4/S6 on screen: the document as the server answered it, its lines read back the same way, the
 * enabled payment methods (S8), and the charge — enabled only when the payments add up to
 * `totalAmount` exactly.
 *
 * Nothing here re-adds money. The four figures are printed with `toPlainString()` on the `BigDecimal`
 * that arrived, and a figure the server did not report is printed as absent rather than as a `0` the
 * document does not have.
 */
@Composable
fun CartScreen(
    session: Session,
    cart: CartState,
    onKeepScanning: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(session, cart) {
        if (cart.methods.isEmpty() && cart.methodsError == null) cart.loadMethods(session)
    }

    val order = cart.order
    val plan = cart.plan()
    val amountErrors = cart.amountErrors()

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("Cart", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "The money below is the server's, printed as it arrived",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = onKeepScanning) { Text("Keep scanning") }
        }

        if (order == null) {
            Text(
                "No sale is open yet: the first article you add opens it, so an empty cart leaves " +
                    "nothing in the database.",
                style = MaterialTheme.typography.bodyMedium,
            )
            return@Column
        }

        DocumentPanel(order)
        HorizontalDivider()
        LinesPanel(order)
        HorizontalDivider()

        if (cart.charged) {
            ChargedPanel(order = order, onNewSale = { cart.reset() })
            return@Column
        }

        PaymentPanel(cart = cart, amountErrors = amountErrors, onReload = {
            scope.launch { cart.loadMethods(session) }
        })
        PlanNote(plan)
        cart.chargeError?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Button(
            onClick = { scope.launch { cart.charge(session) } },
            enabled = plan is ChargePlan.Ready && !cart.charging,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                when {
                    cart.charging -> "Charging…"
                    plan is ChargePlan.Ready -> "Charge ${money(order.totalAmount, order.currency)}"
                    else -> "Charge"
                },
            )
        }
    }
}

@Composable
private fun DocumentPanel(order: SalesOrderRow) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                order.orderNumber?.let { "Sale $it" } ?: "Sale ${order.id ?: "(no id reported)"}",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                "status ${order.status ?: "(not reported)"} · ${order.lines().size} line(s) · " +
                    "currency ${order.currency ?: "(not reported)"}",
                style = MaterialTheme.typography.bodySmall,
            )
            // S4: the four figures the server derived, printed as they arrived and never re-added.
            MoneyRow("subtotal", order.subtotal, order.currency)
            MoneyRow("tax", order.taxTotal, order.currency)
            MoneyRow("rounding", order.roundingAdjustment, order.currency)
            MoneyRow("total", order.totalAmount, order.currency, emphasis = true)
        }
    }
}

@Composable
private fun LinesPanel(order: SalesOrderRow) {
    val lines = order.lines()
    Text("Lines", style = MaterialTheme.typography.titleSmall)
    if (lines.isEmpty()) {
        Text(
            "The sale holds no lines, so it cannot be charged.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        return
    }
    lines.forEach { line -> LineCard(line, order.currency) }
}

/** A line as the document answered it: `subtotal`, `taxAmount` and `finalPrice` are the database's numbers. */
@Composable
private fun LineCard(line: SalesOrderItemRow, currency: String?) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                line.productVariantName?.ifBlank { null } ?: "(unnamed line)",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                "quantity ${line.quantity?.toPlainString() ?: "(not reported)"} · " +
                    "list price ${money(line.listPrice, currency)}",
                style = MaterialTheme.typography.bodySmall,
            )
            MoneyRow("subtotal", line.subtotal, currency)
            MoneyRow("tax", line.taxAmount, currency)
            MoneyRow("final price", line.finalPrice, currency, emphasis = true)
        }
    }
}

/**
 * S8 and S6 side by side: one amount field per **enabled** method, and each refusal printed on the row
 * it belongs to instead of in one banner that covers every method.
 */
@Composable
private fun PaymentPanel(cart: CartState, amountErrors: Map<String, String>, onReload: () -> Unit) {
    Text("Payments", style = MaterialTheme.typography.titleSmall)
    when {
        cart.methodsLoading -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(modifier = Modifier.height(18.dp))
            Text("Reading the payment methods…", style = MaterialTheme.typography.bodySmall)
        }
        cart.methodsError != null -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                cart.methodsError.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = onReload) { Text("Read them again") }
        }
        cart.methods.isEmpty() -> Text(
            "The catalog reports no enabled payment method, so there is no way to state how the sale was " +
                "paid. An operator with lc-admin or lc-currency can enable one.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        else -> cart.methods.forEach { method ->
            PaymentRow(
                method = method,
                amount = method.id?.let { cart.amounts[it] }.orEmpty(),
                error = method.id?.let { amountErrors[it] },
                onAmountChange = { text -> method.id?.let { cart.setAmount(it, text) } },
            )
        }
    }
}

@Composable
private fun PaymentRow(method: PaymentMethodRow, amount: String, error: String?, onAmountChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(method.paymentMethodName.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                Text(method.paymentMethodShortName?.ifBlank { null } ?: "—", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = amount,
                onValueChange = onAmountChange,
                label = { Text("Amount") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
        }
        if (error != null) {
            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

/** S6's half that the operator reads: why the charge button is where it is. */
@Composable
private fun PlanNote(plan: ChargePlan) {
    val note = when (plan) {
        is ChargePlan.Ready -> "The payments add up to the document's total exactly." to false
        is ChargePlan.NotClosing -> plan.detail() to true
        is ChargePlan.NotSendable -> plan.detail to true
        is ChargePlan.NoTotal -> plan.detail to true
        ChargePlan.NothingToPay -> "The document costs nothing, so the server refuses to charge it." to false
    }
    Text(
        note.first,
        style = MaterialTheme.typography.bodySmall,
        color = if (note.second) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ChargedPanel(order: SalesOrderRow, onNewSale: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Charged", style = MaterialTheme.typography.titleSmall)
            Text(
                "Sale ${order.orderNumber ?: order.id} is ${order.status ?: "(no status reported)"}.",
                style = MaterialTheme.typography.bodySmall,
            )
            MoneyRow("total", order.totalAmount, order.currency, emphasis = true)
            Button(onClick = onNewSale) { Text("New sale") }
        }
    }
}

@Composable
private fun MoneyRow(label: String, value: BigDecimal?, currency: String?, emphasis: Boolean = false) {
    val style = if (emphasis) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = style)
        Text(money(value, currency), style = style)
    }
}

/** A figure as it arrived, or the fact that it did not: `null` is never rendered as a `0`. */
private fun money(value: BigDecimal?, currency: String?): String {
    val text = value?.toPlainString() ?: "(not reported)"
    val suffix = currency?.trim().orEmpty()
    return if (suffix.isEmpty()) text else "$text $suffix"
}
