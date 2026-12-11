package com.lifecontrol.android.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S1: every HTTP failure the cart meets becomes one line the operator can act on.
 *
 * The API answers validation and domain failures as `{"status":…,"message":…,"path":…}` — the
 * `ErrorResponse` record in `GlobalExceptionHandler.java:279-280` — so that sentence is the contract
 * and is worth more than any wording this app could invent. What the app must not do is show an
 * exception's class name, which is why the fallback states the status code and nothing else.
 *
 * `401` and `403` are the two that keep a fixed wording on purpose: their bodies are not the same
 * contract. A `401` comes from the resource server before any handler runs, and a `403` from
 * `SalesOrderController`'s role gate (`SalesOrderController.java:141`) whose body says only the
 * generic "Access denied" (`GlobalExceptionHandler.java:232-233`) — neither names the missing role,
 * and both are things the operator fixes outside the app.
 */
class ServerErrorsTest {

    @Test
    fun `a rejected token says so instead of repeating the server's blank body`() {
        assertEquals(
            "The server rejected the token (HTTP 401) — sign in again.",
            ServerErrors.detail(401, null),
        )
    }

    @Test
    fun `a missing role names the roles the endpoint requires`() {
        val detail = ServerErrors.detail(403, """{"status":403,"message":"Access denied"}""")

        assertTrue(detail, detail.contains("lc-sales") && detail.contains("lc-admin"))
        assertTrue(detail, !detail.contains("Access denied"))
    }

    @Test
    fun `the server's own message is the sentence the operator reads`() {
        val body = """{"status":409,"message":"Cannot charge sales order 7f3a: its payments add up to 90.0000, and the document's total is 100.0000.","path":"/api/sales-orders/7f3a/charge"}"""

        assertEquals(
            "Cannot charge sales order 7f3a: its payments add up to 90.0000, and the document's total is 100.0000.",
            ServerErrors.detail(409, body),
        )
    }

    @Test
    fun `a message that arrived padded is read without its padding`() {
        assertEquals("quantity must be greater than 0", ServerErrors.detail(400, """{"message":"  quantity must be greater than 0  "}"""))
    }

    @Test
    fun `an html error page falls back to the status code rather than showing markup`() {
        val html = "<html><body><h1>502 Bad Gateway</h1></body></html>"

        assertEquals("HTTP 502 from the server", ServerErrors.detail(502, html))
    }

    @Test
    fun `an empty body and a null body both fall back to the status code`() {
        assertEquals("HTTP 500 from the server", ServerErrors.detail(500, null))
        assertEquals("HTTP 500 from the server", ServerErrors.detail(500, ""))
        assertEquals("HTTP 500 from the server", ServerErrors.detail(500, "   "))
    }

    @Test
    fun `a body that carries no message falls back to the status code`() {
        assertEquals(
            "HTTP 400 from the server",
            ServerErrors.detail(400, """{"status":400,"path":"/api/sales-orders"}"""),
        )
    }

    @Test
    fun `a blank message and a message that is not a string fall back to the status code`() {
        assertEquals("HTTP 400 from the server", ServerErrors.detail(400, """{"message":"   "}"""))
        assertEquals("HTTP 400 from the server", ServerErrors.detail(400, """{"message":42}"""))
        assertEquals("HTTP 400 from the server", ServerErrors.detail(400, """{"message":null}"""))
        assertEquals("HTTP 400 from the server", ServerErrors.detail(400, """["not","an","object"]"""))
    }
}
