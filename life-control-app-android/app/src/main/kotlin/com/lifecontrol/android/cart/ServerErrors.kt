package com.lifecontrol.android.cart

/**
 * S1. One HTTP failure becomes one line the operator can act on.
 *
 * The API answers its own validation and domain failures as `{"status":…,"message":…,"path":…}` — the
 * `ErrorResponse` record in `GlobalExceptionHandler.java:279-280` — and that sentence names the rule that
 * refused the request, which is more than this app could invent. So it is passed through verbatim
 * (trimmed) instead of being replaced by an "unexpected error" the operator cannot use.
 *
 * `401` and `403` keep a fixed wording, and they are the two cases where the server's own sentence is
 * worth less: a `401` is produced by the resource server before any handler runs, and a `403` by the role
 * gate on `SalesOrderController.java:141` whose body says only "Access denied"
 * (`GlobalExceptionHandler.java:232-233`). Neither names what to do, and both are fixed outside the app —
 * signing in again, or an operator whose Keycloak account lacks `lc-sales`/`lc-admin`.
 *
 * Everything else falls back to the status code and nothing else: an HTML error page from a proxy, an
 * empty body and a body whose `message` is not a string are all failures whose text is not the server's
 * statement, and echoing markup as a sentence would be worse than saying which code arrived.
 *
 * The body is parsed by hand rather than with Gson. The shape is one flat object with one string field,
 * and a parser that throws on a body it does not understand would turn "the request failed" into "the
 * error could not be read" — the fallback below is the whole reason this function exists.
 */
object ServerErrors {

    fun detail(code: Int, body: String?): String = when (code) {
        401 -> "The server rejected the token (HTTP 401) — sign in again."
        403 -> "HTTP 403: this user needs lc-sales or lc-admin to work with a sales order."
        else -> messageOf(body) ?: "HTTP $code from the server"
    }

    /** The `message` field of the server's error object, or `null` when there is nothing to pass through. */
    private fun messageOf(body: String?): String? {
        val raw = body?.trim().orEmpty()
        // A JSON object is the only body shape that carries the server's sentence. An HTML page or a
        // JSON array is not an `ErrorResponse`, so it is not read at all.
        if (!raw.startsWith("{")) return null

        var searchFrom = 0
        while (true) {
            val key = raw.indexOf(MESSAGE_KEY, searchFrom)
            if (key < 0) return null
            val value = stringValueAt(raw, key + MESSAGE_KEY.length)
            // A blank message says nothing, so it is treated as absent rather than shown as an empty line.
            if (value != null) return value.trim().ifEmpty { null }
            searchFrom = key + MESSAGE_KEY.length
        }
    }

    /**
     * The string value that follows the key at [from], or `null` when what follows is not a string.
     *
     * `42`, `null`, `{}` and `[]` are all legal JSON values and none of them is a sentence, so each of
     * them answers the status-code fallback instead of a rendering of itself.
     */
    private fun stringValueAt(raw: String, from: Int): String? {
        var index = from
        while (index < raw.length && raw[index].isWhitespace()) index++
        if (index >= raw.length || raw[index] != ':') return null
        index++
        while (index < raw.length && raw[index].isWhitespace()) index++
        if (index >= raw.length || raw[index] != '"') return null
        index++

        val text = StringBuilder()
        while (index < raw.length) {
            when (val char = raw[index]) {
                '"' -> return text.toString()
                '\\' -> {
                    index++
                    if (index >= raw.length) return null
                    when (val escaped = raw[index]) {
                        '"', '\\', '/' -> text.append(escaped)
                        'b' -> text.append('\b')
                        'f' -> text.append('\u000C')
                        'n' -> text.append('\n')
                        'r' -> text.append('\r')
                        't' -> text.append('\t')
                        'u' -> {
                            if (index + 4 >= raw.length) return null
                            val hex = raw.substring(index + 1, index + 5)
                            val decoded = hex.toIntOrNull(16) ?: return null
                            text.append(decoded.toChar())
                            index += 4
                        }
                        else -> text.append(escaped)
                    }
                }
                else -> text.append(char)
            }
            index++
        }
        // Unterminated string: the body was cut off, so there is no sentence to trust.
        return null
    }

    private const val MESSAGE_KEY = "\"message\""
}
