package com.tonapps.core.paging

import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.tonapps.wallet.data.multichain.account.AccountsWithTotal
import com.tonapps.wallet.data.multichain.account.WalletPerpsTotal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountsPagingCacheSessionTest {
	private val page = AccountsWithTotal(emptyList(), BigDecimal.parseString("0"), WalletPerpsTotal.Empty)

	@Test
	fun `prefetch is discarded when an asset is hidden`() {
		val session = AccountsPagingCacheSession()
		session.setPrefetched("wallet", AccountsPagingCacheSession.Prefetched(page, "generation", 0))

		assertNull(session.takePrefetched("wallet", 1))
	}

	@Test
	fun `prefetch is discarded when an asset is shown`() {
		val session = AccountsPagingCacheSession()
		session.setPrefetched("wallet", AccountsPagingCacheSession.Prefetched(page, "generation", 1))

		assertNull(session.takePrefetched("wallet", 2))
	}

	@Test
	fun `prefetch is discarded after visibility changes twice`() {
		val session = AccountsPagingCacheSession()
		session.setPrefetched("wallet", AccountsPagingCacheSession.Prefetched(page, "generation", 0))

		assertNull(session.takePrefetched("wallet", 2))
	}

	@Test
	fun `matching prefetch retains its generation`() {
		val session = AccountsPagingCacheSession()
		session.setPrefetched("wallet", AccountsPagingCacheSession.Prefetched(page, "generation", 0))

		assertEquals("generation", session.takePrefetched("wallet", 0)?.generation)
	}
}
