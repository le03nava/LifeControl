package com.lifecontrol.android.scan

/**
 * Where the store the search is scoped to comes from (S4). [Use] is the token's claim;
 * [AskProfile] means the claim could not answer, so the server is asked — never guessed.
 */
sealed interface StoreChoice {
    data class Use(val storeId: String) : StoreChoice
    data object AskProfile : StoreChoice
}

/**
 * S4. `company_store_id` is one of the five claims `CurrentUserContext` reads; `Jwt` joins an array
 * of values with a comma, so a user assigned to two stores arrives here as two ids. Picking the first
 * would silently sell against a store nobody chose, and the spike measured a hand-created user whose
 * claim set is partial (`odd/tasks/android-pos-spike.md`, `L11`), which is the case this exists for.
 *
 * A value that is not a store id is equally not an answer: it is not sent to the server as a store
 * either, because a malformed path parameter is a 400 nobody can act on.
 */
object StoreSelector {
    private val STORE_ID =
        Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    fun fromClaim(claim: String?): StoreChoice {
        val values = claim.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val candidate = values.singleOrNull() ?: return StoreChoice.AskProfile
        return if (STORE_ID.matches(candidate)) StoreChoice.Use(candidate) else StoreChoice.AskProfile
    }
}
