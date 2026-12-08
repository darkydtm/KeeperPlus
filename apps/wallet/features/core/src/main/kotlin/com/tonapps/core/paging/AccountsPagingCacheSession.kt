package com.tonapps.core.paging

import com.tonapps.wallet.data.multichain.account.AccountsWithTotal
import java.util.concurrent.ConcurrentHashMap

class AccountsPagingCacheSession {
	data class Prefetched(
		val result: AccountsWithTotal,
		val generation: String,
		val hiddenAssetIds: Set<String>,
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
		hiddenAssetIds: Set<String>,
    ): Prefetched? {
        return prefetchedResults.remove(sessionKey)?.takeIf { it.hiddenAssetIds == hiddenAssetIds }
    }
}
