package com.lifecontrol.android.scan

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * S4: the store the search is scoped to comes from the token's `company_store_id` claim. When the
 * claim is missing, blank, carries several stores (`Jwt` joins an array with a comma) or carries
 * something that is not a store id, the app asks `GET /api/profile` for the server's resolved store
 * instead of picking one — the spike measured a hand-created user with a partial claim set (`L11`).
 */
class StoreSelectorTest {

    private val one = "5dc1df8a-5ad0-4843-b90c-2ac81b94abba"
    private val other = "d5b78f25-1111-2222-3333-444455556666"

    @Test
    fun `an absent claim asks the server`() {
        assertEquals(StoreChoice.AskProfile, StoreSelector.fromClaim(null))
    }

    @Test
    fun `a blank claim asks the server`() {
        assertEquals(StoreChoice.AskProfile, StoreSelector.fromClaim(""))
        assertEquals(StoreChoice.AskProfile, StoreSelector.fromClaim("   "))
    }

    @Test
    fun `one store id is the store`() {
        assertEquals(StoreChoice.Use(one), StoreSelector.fromClaim(one))
    }

    @Test
    fun `surrounding whitespace does not make it ambiguous`() {
        assertEquals(StoreChoice.Use(one), StoreSelector.fromClaim("  $one  "))
    }

    @Test
    fun `several stores are never resolved by taking the first`() {
        assertEquals(StoreChoice.AskProfile, StoreSelector.fromClaim("$one,$other"))
        assertEquals(StoreChoice.AskProfile, StoreSelector.fromClaim("$one, $other"))
    }

    @Test
    fun `a claim that is not a store id asks the server instead of being sent`() {
        assertEquals(StoreChoice.AskProfile, StoreSelector.fromClaim("store-1"))
        assertEquals(StoreChoice.AskProfile, StoreSelector.fromClaim("null"))
    }
}
