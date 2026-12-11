package com.lifecontrol.android.data

/**
 * Spring Data's page envelope, which is how the search answers: `{"content": [...],
 * "totalElements": n, ...}`. Only the two fields the scanner needs are declared — the page's own
 * bookkeeping (`pageable`, `sort`, `numberOfElements`) describes the request the app just made.
 */
data class PageEnvelope<T>(
    val content: List<T> = emptyList(),
    val totalElements: Long = 0,
)
