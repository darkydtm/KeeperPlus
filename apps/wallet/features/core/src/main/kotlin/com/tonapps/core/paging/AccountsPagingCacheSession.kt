package com.tonapps.core.paging

import com.tonapps.wallet.data.multichain.account.AccountsWithTotal
import java.util.concurrent.ConcurrentHashMap

class AccountsPagingCacheSession {
	data class Prefetched(
		val result: AccountsWithTotal,
		val generation: String,
		val visibilityVersion: Long,
	)

    private val prefetchedResults =
        ConcurrentHashMap<String, Prefetched>()

    fun setPrefetched(
        sessionKey: String,
        result: Prefetched,
    ) {
        prefetchedResults[sessionKey] = result
    }

    fun takePrefetched(
        sessionKey: String,
		visibilityVersion: Long,
    ): Prefetched? {
        return prefetchedResults.remove(sessionKey)?.takeIf { it.visibilityVersion == visibilityVersion }
    }
}
