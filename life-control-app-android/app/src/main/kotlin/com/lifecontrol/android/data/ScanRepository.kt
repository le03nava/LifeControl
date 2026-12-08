package com.lifecontrol.android.data

import com.lifecontrol.android.scan.BarcodeResolution
import com.lifecontrol.android.scan.ScanOutcome
import com.lifecontrol.android.scan.StoreChoice
import com.lifecontrol.android.scan.StoreSelector
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/** Which store the search is scoped to, and where the answer came from (S4). */
sealed interface StoreResolution {
    data class Resolved(val storeId: String, val source: Source) : StoreResolution {
        enum class Source {
            /** The token's `company_store_id` claim. */
            TOKEN_CLAIM,

            /** `GET /api/profile`'s resolved `companyStoreId`, when the claim could not answer. */
            PROFILE,
        }
    }

    /** Neither source answered. The screen says so and searches nothing. */
    data class Unresolved(val detail: String) : StoreResolution
}

/** A failed scan, with a message the operator can act on rather than an exception's class name. */
class ScanFailure(message: String) : Exception(message)

/**
 * S4 and S3 as one call: resolve the store, ask the server for the scanned value, and hand the rows to
 * the selection rule. The app never decides which store to sell against and never decides which row is
 * the article.
 *
 * The store is resolved once per session and kept: it cannot change mid-token, and a read per scan
 * would make the search's cost depend on the profile's.
 */
class ScanRepository(
    private val variants: ProductVariantApi,
    private val profile: ProfileApi,
) {
    private var cachedStore: StoreResolution? = null

    suspend fun store(session: Session): StoreResolution {
        cachedStore?.let { return it }
        val resolved = when (val claim = StoreSelector.fromClaim(session.facts.claims[STORE_CLAIM])) {
            is StoreChoice.Use -> StoreResolution.Resolved(claim.storeId, StoreResolution.Resolved.Source.TOKEN_CLAIM)
            StoreChoice.AskProfile -> resolveStoreFromProfile(session)
        }
        cachedStore = resolved
        return resolved
    }

    suspend fun scan(scanned: String, session: Session): Result<ScanOutcome> {
        // A blank scan is answered before any request: an empty `q` is not a search the server can
        // honour (it answers an empty page) and it would spend a round trip saying nothing.
        if (scanned.isBlank()) return Result.success(ScanOutcome.Blank)

        return when (val store = store(session)) {
            is StoreResolution.Unresolved -> Result.failure(ScanFailure(store.detail))
            is StoreResolution.Resolved -> try {
                val page = variants.search(
                    query = scanned.trim(),
                    storeId = store.storeId,
                    authorization = bearer(session),
                )
                Result.success(BarcodeResolution.resolve(scanned, page.content, page.totalElements))
            } catch (failure: HttpException) {
                Result.failure(ScanFailure(describe(failure)))
            } catch (failure: Exception) {
                Result.failure(ScanFailure(failure.message ?: "the search request failed"))
            }
        }
    }

    private suspend fun resolveStoreFromProfile(session: Session): StoreResolution = try {
        val storeId = profile.profile(bearer(session)).companyStoreId
        if (storeId.isNullOrBlank()) {
            StoreResolution.Unresolved(
                "The token carries no usable $STORE_CLAIM and /api/profile resolved no store for this " +
                    "user, so there is nothing to search inside.",
            )
        } else {
            StoreResolution.Resolved(storeId, StoreResolution.Resolved.Source.PROFILE)
        }
    } catch (failure: HttpException) {
        StoreResolution.Unresolved("Resolving the store failed: ${describe(failure)}")
    } catch (failure: Exception) {
        StoreResolution.Unresolved(
            "Resolving the store failed: ${failure.message ?: "the profile request failed"}",
        )
    }

    private fun bearer(session: Session) = "Bearer ${session.accessToken}"

    private fun describe(failure: HttpException): String = when (failure.code()) {
        401 -> "the server rejected the token (HTTP 401) — sign in again"
        403 -> "HTTP 403: this user needs lc-sales or lc-admin for the store being searched"
        else -> "HTTP ${failure.code()} from the server"
    }

    companion object {
        private const val STORE_CLAIM = "company_store_id"

        fun create(config: ApiConfig = ApiConfig.DEFAULT): ScanRepository {
            val retrofit = Retrofit.Builder()
                .baseUrl(config.apiBaseUrl)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
            return ScanRepository(
                variants = retrofit.create(ProductVariantApi::class.java),
                profile = retrofit.create(ProfileApi::class.java),
            )
        }
    }
}
