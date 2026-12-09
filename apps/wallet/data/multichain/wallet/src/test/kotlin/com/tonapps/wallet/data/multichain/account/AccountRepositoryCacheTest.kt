package com.tonapps.wallet.data.multichain.account

import android.content.SharedPreferences
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.tonapps.chainkit.core.chain.model.account.Address
import com.tonapps.chainkit.core.chain.model.account.Chain
import com.tonapps.wallet.api.API
import com.tonapps.wallet.data.cache.JsonCacheRepository
import com.tonapps.wallet.data.cache.JsonResponseCache
import com.tonapps.wallet.data.multichain.wallet.McWalletEntity
import com.tonapps.wallet.data.multichain.wallet.McWalletType
import com.tonapps.wallet.data.settings.SettingsRepository
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import io.walletapi.models.Asset
import io.walletapi.models.AssetInfo
import io.walletapi.models.AssetPrice
import io.walletapi.models.GetWalletAssets200Response
import io.walletapi.models.WalletPerps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit

class AccountRepositoryCacheTest {

    private val tonAccount = AccountEntity(
        walletId = WALLET_ID,
        network = Chain.Ton.Mainnet.network.type.id,
        mode = Chain.Ton.Mainnet.network.mode.id,
        displayAddress = "0:27bafbc6d4a559505c397864e9e2a68c69ffbea37c61f34b54d114231d3906f3",
        publicKey = "",
        segwitPublicKey = "",
        addressType = Address.Type.TonV5R1,
        id = "ton-v5r1",
    )

    private val solAccount = AccountEntity(
        walletId = WALLET_ID,
        network = Chain.Solana.Mainnet.network.type.id,
        mode = Chain.Solana.Mainnet.network.mode.id,
        displayAddress = SOL_PRIMARY_ADDRESS,
        publicKey = "",
        segwitPublicKey = "",
        addressType = Address.Type.Default,
        id = "sol",
    )

    private val api = mockk<API>()
    private val jsonCacheRepository = mockk<JsonCacheRepository>()
    private val settings = mockk<SettingsRepository>()
	private val preferences = mockk<SharedPreferences>()
	private val editor = mockk<SharedPreferences.Editor>()
	private val hiddenByKey = mutableMapOf<String, Set<String>>()

    private val repository = newRepository()

	private fun newRepository() = AccountRepositoryImpl(
        accountDao = mockk { coEvery { getAccountsByWalletId(WALLET_ID) } returns listOf(tonAccount, solAccount) },
        walletDao = mockk {
            coEvery { getWallet(WALLET_ID) } returns McWalletEntity(
                credentialId = "credential",
                name = "Wallet",
                id = WALLET_ID,
                color = 0,
                type = McWalletType.Multicoin,
            )
        },
        credentialDao = mockk(),
        walletBundleDao = mockk(),
        jsonCacheRepository = jsonCacheRepository,
        appKeyRepository = mockk(),
        deviceRepository = mockk(),
        provider = mockk(),
        settings = settings,
        api = api,
        perpetualRepository = mockk(),
        earnRepository = mockk(),
    )

    init {
		every { settings.prefs } returns preferences
		every { preferences.getStringSet(any(), any()) } answers { hiddenByKey[firstArg()]?.toMutableSet() ?: mutableSetOf() }
		every { preferences.edit() } returns editor
		every { editor.putStringSet(any(), any()) } answers {
			hiddenByKey[firstArg()] = secondArg<Set<String>>().toSet()
			editor
		}
		every { editor.apply() } just Runs
        every { settings.currency.code } returns CURRENCY
        every { settings.isSafeModeEnabled(any(), any()) } returns false
        every { settings.hideDustAssets } returns false
		coEvery { jsonCacheRepository.getJson(any(), any(), any()) } returns null
        coEvery { jsonCacheRepository.save(any(), any(), any(), any()) } just Runs
    }

	@Test
	fun `hiding an asset does not send visibility to the server`() = runTest {
		every { api.multichain.wallets.saveWalletAssetsFilters(any(), any(), any()) } just Runs
		val wallets = api.multichain.wallets

		repository.setAssetVisibility(WALLET_ID, TON_ASSET_ID, visible = false)

		verify(exactly = 0) { wallets.saveWalletAssetsFilters(any(), any(), any()) }
	}

	@Test
	fun `local visibility filters network cached and single asset results`() = runTest {
		givenNetworkBalance(FRESH_BALANCE)
		givenDiskBalance(STALE_BALANCE)
		givenSingleAsset(TON_ASSET_ID, tonAsset(FRESH_BALANCE).copy(isHidden = true))

		assertEquals(false, repository.fetchAccount(WALLET_ID, TON_ASSET_ID)?.isHidden)
		repository.setAssetVisibility(WALLET_ID, TON_ASSET_ID, visible = false)
		assertEquals(true, repository.findAccount(WALLET_ID, TON_ASSET_ID)?.isHidden)
		assertEquals(true, newRepository().fetchAccount(WALLET_ID, TON_ASSET_ID)?.isHidden)
		assertEquals(emptyList<Any>(), repository.fetchAccounts(WALLET_ID).accounts)
		assertEquals(true, repository.fetchAccounts(WALLET_ID, showHidden = true).accounts.single().isHidden)
		assertEquals(emptyList<Any>(), repository.getCachedAccounts(WALLET_ID)?.accounts)
		assertEquals(true, repository.getCachedAccounts(WALLET_ID, showHidden = true)?.accounts?.single()?.isHidden)
		repository.setAssetVisibility(WALLET_ID, TON_ASSET_ID, visible = true)
		assertEquals(false, repository.findAccount(WALLET_ID, TON_ASSET_ID)?.isHidden)
		assertEquals(false, repository.fetchAccounts(WALLET_ID).accounts.single().isHidden)
	}

	@Test
	fun `observed cached assets use local visibility`() = runTest(timeout = kotlin.time.Duration.parse("10s")) {
		every { jsonCacheRepository.observeJson(any(), any(), WALLET_ID) } returns
			flowOf(JsonResponseCache.encode(assetsResponse(STALE_BALANCE)))
		repository.setAssetVisibility(WALLET_ID, TON_ASSET_ID, visible = false)
		val query = WalletAssetsQuery(WALLET_ID, CURRENCY, verifiedOnly = false, hideDust = false)

		assertEquals(emptyList<Any>(), repository.observeCachedAccounts(query).first())
		assertEquals(true, repository.observeCachedAccounts(query.copy(showHidden = true)).first().single().isHidden)
	}

	@Test
	fun `server hidden asset is visible without local preference`() = runTest {
		givenNetworkAnswer { assetsResponse(FRESH_BALANCE).copy(assets = listOf(tonAsset(FRESH_BALANCE).copy(isHidden = true))) }

		val page = repository.fetchAccounts(WALLET_ID)

		assertEquals(false, page.accounts.single().isHidden)
		verify {
			api.multichain.wallets.getWalletAssets(
				walletId = WALLET_ID, currencies = any(), assetIds = any(), capabilities = any(),
				chain = any(), network = any(), search = any(), availableOnly = any(), showHidden = true,
				showAll = false, verifiedOnly = any(), hideDust = any(), limit = any(), cursor = any(), xWalletId = any(),
			)
		}
	}

	@Test
	fun `offline cache includes loaded later pages after hiding the first page`() = runTest(timeout = kotlin.time.Duration.parse("10s")) {
		val saved = mutableMapOf<String, String>()
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers {
			saved[secondArg()] = thirdArg()
		}
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(FRESH_BALANCE).copy(nextCursor = "page2")
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "generation")
		response = assetsResponse(FRESH_BALANCE).copy(assets = listOf(solUsdt(FRESH_BALANCE, SOL_PRIMARY_ADDRESS)))
		repository.fetchAccounts(WALLET_ID, cursor = "page2", cacheGeneration = "generation")
		repository.setAssetVisibility(WALLET_ID, TON_ASSET_ID, visible = false)

		val cached = newRepository().getCachedAccounts(WALLET_ID)

		assertEquals(listOf(SOL_USDT_ID), cached?.accounts?.map { it.asset.id })
	}

	@Test
	fun `independent first page does not interrupt active paging snapshot`() = runTest(timeout = kotlin.time.Duration.parse("10s")) {
		val saved = mutableMapOf<String, String>()
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers { saved[secondArg()] = thirdArg() }
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(FRESH_BALANCE).copy(nextCursor = "next")
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "paging")
		repository.fetchAccounts(WALLET_ID)
		response = assetsResponse(FRESH_BALANCE).copy(assets = listOf(solUsdt(FRESH_BALANCE, SOL_PRIMARY_ADDRESS)))
		repository.fetchAccounts(WALLET_ID, cursor = "next", cacheGeneration = "paging")

		assertEquals(listOf(TON_ASSET_ID, SOL_USDT_ID), newRepository().getCachedAccounts(WALLET_ID)?.accounts?.map { it.asset.id })
	}

	@Test
	fun `complete independent refresh replaces an interrupted page snapshot`() = runTest(timeout = kotlin.time.Duration.parse("10s")) {
		val saved = mutableMapOf<String, String>()
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers { saved[secondArg()] = thirdArg() }
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(STALE_BALANCE).copy(nextCursor = "next")
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "interrupted")
		response = assetsResponse(FRESH_BALANCE)

		repository.fetchAccounts(WALLET_ID)

		assertEquals(FRESH_BALANCE, newRepository().getCachedAccounts(WALLET_ID)?.accounts?.single()?.balance?.available)
	}

	@Test
	fun `older paging response does not overwrite a newer complete snapshot`() = runTest(timeout = kotlin.time.Duration.parse("10s")) {
		val saved = mutableMapOf<String, String>()
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers { saved[secondArg()] = thirdArg() }
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(STALE_BALANCE).copy(nextCursor = "next")
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "old")
		response = assetsResponse(FRESH_BALANCE)
		repository.fetchAccounts(WALLET_ID)
		response = assetsResponse(STALE_BALANCE).copy(assets = listOf(solUsdt(STALE_BALANCE, SOL_PRIMARY_ADDRESS)))
		repository.fetchAccounts(WALLET_ID, cursor = "next", cacheGeneration = "old")

		val cached = newRepository().getCachedAccounts(WALLET_ID)
		assertEquals(listOf(TON_ASSET_ID), cached?.accounts?.map { it.asset.id })
		assertEquals(FRESH_BALANCE, cached?.accounts?.single()?.balance?.available)
	}

	@Test
	fun `newer complete snapshot replaces a completed older paging snapshot`() = runTest(timeout = kotlin.time.Duration.parse("10s")) {
		val saved = mutableMapOf<String, String>()
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers { saved[secondArg()] = thirdArg() }
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(STALE_BALANCE).copy(nextCursor = "next")
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "old")
		response = assetsResponse(STALE_BALANCE).copy(assets = listOf(solUsdt(STALE_BALANCE, SOL_PRIMARY_ADDRESS)))
		repository.fetchAccounts(WALLET_ID, cursor = "next", cacheGeneration = "old")
		response = assetsResponse(FRESH_BALANCE)
		repository.fetchAccounts(WALLET_ID)

		val cached = newRepository().getCachedAccounts(WALLET_ID)
		assertEquals(listOf(TON_ASSET_ID), cached?.accounts?.map { it.asset.id })
		assertEquals(FRESH_BALANCE, cached?.accounts?.single()?.balance?.available)
	}

	@Test
	fun `late intermediate first page cannot overwrite a newer complete snapshot`() = runBlocking {
		val saved = java.util.concurrent.ConcurrentHashMap<String, String>()
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers { saved[secondArg()] = thirdArg() }
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		val started = CountDownLatch(1)
		val release = CountDownLatch(1)
		val calls = AtomicInteger()
		givenNetworkAnswer {
			when (calls.incrementAndGet()) {
				1 -> assetsResponse(STALE_BALANCE).copy(nextCursor = "next")
				2 -> {
					started.countDown()
					check(release.await(10, TimeUnit.SECONDS))
					assetsResponse(STALE_BALANCE)
				}
				else -> assetsResponse(FRESH_BALANCE)
			}
		}
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "paging")
		val delayed = async(Dispatchers.IO) { repository.fetchAccounts(WALLET_ID) }
		try {
			check(started.await(10, TimeUnit.SECONDS))
			repository.fetchAccounts(WALLET_ID)
		} finally {
			release.countDown()
		}
		delayed.await()

		assertEquals(FRESH_BALANCE, newRepository().getCachedAccounts(WALLET_ID)?.accounts?.single()?.balance?.available)
	}

	@Test
	fun `incomplete refresh does not replace a complete snapshot of equal size`() = runTest(timeout = kotlin.time.Duration.parse("10s")) {
		val saved = mutableMapOf<String, String>()
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers { saved[secondArg()] = thirdArg() }
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(STALE_BALANCE)
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID)
		response = assetsResponse(FRESH_BALANCE).copy(nextCursor = "next")
		repository.fetchAccounts(WALLET_ID)

		assertEquals(STALE_BALANCE, newRepository().getCachedAccounts(WALLET_ID)?.accounts?.single()?.balance?.available)
	}

	@Test
	fun `cache write failure does not discard a successful network response`() = runTest(timeout = kotlin.time.Duration.parse("10s")) {
		givenNetworkBalance(FRESH_BALANCE)
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } throws IllegalStateException("cache unavailable")

		assertEquals(FRESH_BALANCE, repository.fetchAccounts(WALLET_ID).accounts.single().balance.available)
	}

	@Test
	fun `cancellation after cache upsert prevents an older paging snapshot from replacing it`() = runBlocking {
		val saved = mutableMapOf<String, String>()
		var writes = 0
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers {
			writes++
			saved[secondArg()] = thirdArg()
			if (writes == 2) throw kotlinx.coroutines.CancellationException("cancelled after upsert")
		}
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(STALE_BALANCE).copy(nextCursor = "next")
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "paging")
		response = assetsResponse(FRESH_BALANCE)
		assertThrows(kotlinx.coroutines.CancellationException::class.java) {
			runBlocking { repository.fetchAccounts(WALLET_ID) }
		}
		response = assetsResponse(STALE_BALANCE).copy(assets = listOf(solUsdt(STALE_BALANCE, SOL_PRIMARY_ADDRESS)))
		repository.fetchAccounts(WALLET_ID, cursor = "next", cacheGeneration = "paging")

		assertEquals(2, writes)
		assertEquals(FRESH_BALANCE, newRepository().getCachedAccounts(WALLET_ID)?.accounts?.single()?.balance?.available)
	}

	@Test
	fun `cancellation after paging upsert prevents an older generation from replacing it`() = runBlocking {
		val saved = mutableMapOf<String, String>()
		var writes = 0
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers {
			writes++
			saved[secondArg()] = thirdArg()
			if (writes == 2) throw kotlinx.coroutines.CancellationException("cancelled after upsert")
		}
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(STALE_BALANCE).copy(nextCursor = "next")
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "old")
		response = assetsResponse(FRESH_BALANCE)
		assertThrows(kotlinx.coroutines.CancellationException::class.java) {
			runBlocking { repository.fetchAccounts(WALLET_ID, cacheGeneration = "new") }
		}
		response = assetsResponse(STALE_BALANCE).copy(assets = listOf(solUsdt(STALE_BALANCE, SOL_PRIMARY_ADDRESS)))
		repository.fetchAccounts(WALLET_ID, cursor = "next", cacheGeneration = "old")

		assertEquals(2, writes)
		assertEquals(FRESH_BALANCE, newRepository().getCachedAccounts(WALLET_ID)?.accounts?.single()?.balance?.available)
	}

	@Test
	fun `paging cache recovers after a failed page write`() = runTest(timeout = kotlin.time.Duration.parse("10s")) {
		val saved = mutableMapOf<String, String>()
		var writes = 0
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers {
			writes++
			if (writes == 2) throw IllegalStateException("cache unavailable")
			saved[secondArg()] = thirdArg()
		}
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(STALE_BALANCE).copy(nextCursor = "p2")
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "paging")
		response = assetsResponse(STALE_BALANCE).copy(assets = listOf(solUsdt(STALE_BALANCE, SOL_PRIMARY_ADDRESS)), nextCursor = "p3")
		repository.fetchAccounts(WALLET_ID, cursor = "p2", cacheGeneration = "paging")
		response = assetsResponse(FRESH_BALANCE)
		repository.fetchAccounts(WALLET_ID, cursor = "p3", cacheGeneration = "paging")

		assertEquals(3, writes)
		assertEquals(listOf(TON_ASSET_ID, SOL_USDT_ID, TON_ASSET_ID), newRepository().getCachedAccounts(WALLET_ID)?.accounts?.map { it.asset.id })
	}

	@Test
	fun `cancellation while writing cache cancels successful network fetch`() {
		givenNetworkBalance(FRESH_BALANCE)
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } throws kotlinx.coroutines.CancellationException("cancelled")

		assertThrows(kotlinx.coroutines.CancellationException::class.java) {
			runBlocking { repository.fetchAccounts(WALLET_ID) }
		}
	}

	@Test
	fun `incomplete refresh keeps the full snapshot after the page limit`() = runTest(timeout = kotlin.time.Duration.parse("10s")) {
		val saved = mutableMapOf<String, String>()
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers { saved[secondArg()] = thirdArg() }
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(STALE_BALANCE).copy(nextCursor = "1")
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "paging")
		for (page in 1..9) {
			response = assetsResponse(STALE_BALANCE).copy(nextCursor = "${page + 1}")
			repository.fetchAccounts(WALLET_ID, cursor = "$page", cacheGeneration = "paging")
		}
		response = assetsResponse(FRESH_BALANCE).copy(nextCursor = "1")

		repository.fetchAccounts(WALLET_ID)

		val cached = newRepository().getCachedAccounts(WALLET_ID)
		assertEquals(10, cached?.accounts?.size)
		assertEquals(STALE_BALANCE, cached?.accounts?.first()?.balance?.available)
	}

	@Test
	fun `cache read failure does not discard a successful network response`() = runTest(timeout = kotlin.time.Duration.parse("10s")) {
		givenNetworkBalance(FRESH_BALANCE)
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } throws IllegalStateException("cache unavailable")

		val result = repository.fetchAccounts(WALLET_ID)

		assertEquals(FRESH_BALANCE, result.accounts.single().balance.available)
	}

	@Test
	fun `cancellation while reading cache cancels successful network fetch`() {
		givenNetworkBalance(FRESH_BALANCE)
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } throws kotlinx.coroutines.CancellationException("cancelled")

		assertThrows(kotlinx.coroutines.CancellationException::class.java) {
			runBlocking { repository.fetchAccounts(WALLET_ID) }
		}
	}

	@Test
	fun `first page refresh keeps a complete offline snapshot`() = runTest {
		val saved = mutableMapOf<String, String>()
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers { saved[secondArg()] = thirdArg() }
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(STALE_BALANCE).copy(nextCursor = "next")
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "old")
		response = assetsResponse(STALE_BALANCE).copy(assets = listOf(solUsdt(STALE_BALANCE, SOL_PRIMARY_ADDRESS)))
		repository.fetchAccounts(WALLET_ID, cursor = "next", cacheGeneration = "old")
		response = assetsResponse(FRESH_BALANCE).copy(nextCursor = "next")
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "new")

		assertEquals(listOf(TON_ASSET_ID, SOL_USDT_ID), newRepository().getCachedAccounts(WALLET_ID)?.accounts?.map { it.asset.id })
	}

	@Test
	fun `failed newer request does not prevent older success from being cached`() = runBlocking {
		val saved = java.util.concurrent.ConcurrentHashMap<String, String>()
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers { saved[secondArg()] = thirdArg() }
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		val started = CountDownLatch(1)
		val release = CountDownLatch(1)
		val calls = AtomicInteger()
		givenNetworkAnswer {
			if (calls.incrementAndGet() == 1) {
				started.countDown()
				check(release.await(10, TimeUnit.SECONDS))
				assetsResponse(FRESH_BALANCE)
			} else {
				throw IOException("offline")
			}
		}
		val older = async(Dispatchers.IO) { repository.fetchAccounts(WALLET_ID, cacheGeneration = "old") }
		try {
			check(started.await(10, TimeUnit.SECONDS))
			assertThrows(Exception::class.java) {
				runBlocking { repository.fetchAccounts(WALLET_ID, cacheGeneration = "new") }
			}
		} finally {
			release.countDown()
		}
		older.await()

		assertEquals(FRESH_BALANCE, newRepository().getCachedAccounts(WALLET_ID)?.accounts?.single()?.balance?.available)
	}

	@Test
	fun `old generation cannot append to a newer cached snapshot`() = runTest {
		val saved = mutableMapOf<String, String>()
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers { saved[secondArg()] = thirdArg() }
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(STALE_BALANCE).copy(nextCursor = "same")
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "old")
		response = assetsResponse(FRESH_BALANCE).copy(nextCursor = "same")
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "new")
		response = assetsResponse(STALE_BALANCE).copy(assets = listOf(solUsdt(STALE_BALANCE, SOL_PRIMARY_ADDRESS)))
		repository.fetchAccounts(WALLET_ID, cursor = "same", cacheGeneration = "old")

		val cached = newRepository().getCachedAccounts(WALLET_ID)
		assertEquals(listOf(TON_ASSET_ID), cached?.accounts?.map { it.asset.id })
		assertEquals(FRESH_BALANCE, cached?.accounts?.single()?.balance?.available)
	}

	@Test
	fun `offline snapshot is limited to ten pages`() = runTest {
		val saved = mutableMapOf<String, String>()
		coEvery { jsonCacheRepository.save(any(), any(), any(), WALLET_ID) } answers { saved[secondArg()] = thirdArg() }
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } answers { saved[secondArg()] }
		var response = assetsResponse(FRESH_BALANCE).copy(nextCursor = "1")
		givenNetworkAnswer { response }
		repository.fetchAccounts(WALLET_ID, cacheGeneration = "generation")
		for (page in 1..10) {
			response = assetsResponse(FRESH_BALANCE).copy(nextCursor = "${page + 1}")
			repository.fetchAccounts(WALLET_ID, cursor = "$page", cacheGeneration = "generation")
		}

		assertEquals(10, newRepository().getCachedAccounts(WALLET_ID)?.accounts?.size)
	}

	@Test
	fun `hidden assets do not discard the next cursor`() = runTest {
		givenNetworkAnswer { assetsResponse(FRESH_BALANCE).copy(nextCursor = "next") }
		repository.setAssetVisibility(WALLET_ID, TON_ASSET_ID, visible = false)

		val page = repository.fetchAccounts(WALLET_ID)

		assertEquals(emptyList<Any>(), page.accounts)
		assertEquals("next", page.nextCursor)
	}

	@Test
	fun `late list response uses the newest local visibility`() = runBlocking {
		val started = CountDownLatch(1)
		val release = CountDownLatch(1)
		givenNetworkAnswer {
			started.countDown()
			check(release.await(10, TimeUnit.SECONDS))
			assetsResponse(FRESH_BALANCE)
		}
		val result = async(Dispatchers.IO) { repository.fetchAccounts(WALLET_ID, showHidden = true) }
		try {
			check(started.await(10, TimeUnit.SECONDS))
			repository.setAssetVisibility(WALLET_ID, TON_ASSET_ID, visible = false)
		} finally {
			release.countDown()
		}

		assertEquals(true, result.await().accounts.single().isHidden)
		assertEquals(true, repository.findAccount(WALLET_ID, TON_ASSET_ID)?.isHidden)
	}

	@Test
	fun `visibility version changes after hiding and showing the same asset`() = runTest {
		val initial = repository.assetVisibilityVersion()
		repository.setAssetVisibility(WALLET_ID, TON_ASSET_ID, visible = false)
		repository.setAssetVisibility(WALLET_ID, TON_ASSET_ID, visible = true)

		assertEquals(initial + 2, repository.assetVisibilityVersion())
	}

	@Test
	fun `visibility preferences are isolated by wallet`() = runTest {
		repository.setAssetVisibility(WALLET_ID, TON_ASSET_ID, visible = false)
		assertEquals(setOf(TON_ASSET_ID), hiddenByKey["multichain_hidden_assets_$WALLET_ID"])
		repository.setAssetVisibility("another", TON_ASSET_ID, visible = true)
		assertEquals(setOf(TON_ASSET_ID), hiddenByKey["multichain_hidden_assets_$WALLET_ID"])
		assertEquals(emptySet<String>(), hiddenByKey["multichain_hidden_assets_another"])
	}

    @Test
    fun `disk snapshot read after a network fetch keeps the network balance`() = runTest {
        givenNetworkBalance(FRESH_BALANCE)
        givenDiskBalance(STALE_BALANCE)

        repository.fetchAccounts(WALLET_ID)
        repository.getCachedAccounts(WALLET_ID, capabilities = listOf(AssetCapability.Swap))

        assertEquals(FRESH_BALANCE, repository.findAccount(WALLET_ID, TON_ASSET_ID)?.balance?.available)
    }

    @Test
    fun `disk snapshot fills an account not fetched from network`() = runTest {
        givenDiskBalance(STALE_BALANCE)

        repository.getCachedAccounts(WALLET_ID)

        assertEquals(STALE_BALANCE, repository.findAccount(WALLET_ID, TON_ASSET_ID)?.balance?.available)
    }

    @Test
    fun `network fetch replaces an account filled from disk`() = runTest {
        givenDiskBalance(STALE_BALANCE)
        givenNetworkBalance(FRESH_BALANCE)

        repository.getCachedAccounts(WALLET_ID)
        repository.fetchAccounts(WALLET_ID)

        assertEquals(FRESH_BALANCE, repository.findAccount(WALLET_ID, TON_ASSET_ID)?.balance?.available)
    }

    @Test
    fun `cached page shows accounts fetched this session instead of the snapshot rows`() = runTest {
        givenNetworkBalance(FRESH_BALANCE)
        givenDiskBalance(STALE_BALANCE)

        repository.fetchAccounts(WALLET_ID)
        val page = repository.getCachedAccounts(
            WALLET_ID,
            capabilities = listOf(AssetCapability.Swap),
            preferFetchedAccounts = true,
        )
        val snapshot = repository.getCachedAccounts(WALLET_ID, capabilities = listOf(AssetCapability.Swap))

        assertEquals(FRESH_BALANCE, page?.accounts?.single()?.balance?.available)
        assertEquals(STALE_BALANCE, snapshot?.accounts?.single()?.balance?.available)
    }

    @Test
    fun `list response that started before a single-asset read keeps and shows the newer balance`() = runBlocking {
        val listStarted = CountDownLatch(1)
        val releaseList = CountDownLatch(1)
        givenNetworkAnswer {
            listStarted.countDown()
			check(releaseList.await(10, TimeUnit.SECONDS))
            assetsResponse(STALE_BALANCE)
        }
        every {
            api.multichain.wallets.getWalletAsset(
                walletId = WALLET_ID,
                assetId = TON_ASSET_ID,
                currencies = any(),
                network = any(),
                xWalletId = any(),
            )
        } returns tonAsset(FRESH_BALANCE)

        val list = async(Dispatchers.IO) { repository.fetchAccounts(WALLET_ID) }
		try {
			check(listStarted.await(10, TimeUnit.SECONDS))
			repository.findAccount(WALLET_ID, TON_ASSET_ID, forceRefresh = true)
		} finally {
			releaseList.countDown()
		}
        val page = list.await()

        assertEquals(FRESH_BALANCE, page.accounts.single().balance.available)
        assertEquals(FRESH_BALANCE, repository.findAccount(WALLET_ID, TON_ASSET_ID)?.balance?.available)
    }

    @Test
    fun `forced single-asset read falls back to the cached account when the network fails`() = runTest {
        givenDiskBalance(STALE_BALANCE)
        givenSingleAssetFailure()

        repository.getCachedAccounts(WALLET_ID)

        assertEquals(
            STALE_BALANCE,
            repository.findAccount(WALLET_ID, TON_ASSET_ID, forceRefresh = true)?.balance?.available,
        )
    }

    @Test
    fun `single-asset fetch reports the network failure instead of the cached account`() {
        givenDiskBalance(STALE_BALANCE)
        givenSingleAssetFailure()

        runBlocking { repository.getCachedAccounts(WALLET_ID) }

        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.fetchAccount(WALLET_ID, TON_ASSET_ID) }
        }
    }

    @Test
    fun `list response skips an asset on a chain unknown to this build`() = runTest {
        givenNetworkAnswer {
            GetWalletAssets200Response(
                assets = listOf(unknownChainAsset(), tonAsset(FRESH_BALANCE)),
                fiatPrice = mapOf(CURRENCY to "0"),
                nextCursor = "",
            )
        }

        val page = repository.fetchAccounts(WALLET_ID)

        assertEquals(listOf(TON_ASSET_ID), page.accounts.map { it.asset.id })
    }

    @Test
    fun `single-asset fetch of an asset on a chain unknown to this build returns null`() = runTest {
        every {
            api.multichain.wallets.getWalletAsset(
                walletId = WALLET_ID,
                assetId = UNKNOWN_CHAIN_ASSET_ID,
                currencies = any(),
                network = any(),
                xWalletId = any(),
            )
        } returns unknownChainAsset()

        assertNull(repository.fetchAccount(WALLET_ID, UNKNOWN_CHAIN_ASSET_ID))
    }

    @Test
    fun `single-asset read answered for the other TON contract takes the primary contract's balance`() = runTest {
        every {
            api.multichain.wallets.getWalletAsset(
                walletId = WALLET_ID,
                assetId = TON_ASSET_ID,
                currencies = any(),
                network = any(),
                xWalletId = any(),
            )
        } returns tonAsset(STALE_BALANCE, Address.Type.TonV4R2)
        givenNetworkAnswer {
            GetWalletAssets200Response(
                assets = listOf(tonAsset(STALE_BALANCE, Address.Type.TonV4R2), tonAsset(FRESH_BALANCE)),
                fiatPrice = mapOf(CURRENCY to "0"),
                nextCursor = "",
            )
        }

        val account = repository.fetchAccount(WALLET_ID, TON_ASSET_ID)

        assertEquals(tonAccount.id, account?.data?.id)
        assertEquals(FRESH_BALANCE, account?.balance?.available)
    }

    @Test
    fun `primary TON contract missing from the list holds none of the asset`() = runTest {
        every {
            api.multichain.wallets.getWalletAsset(
                walletId = WALLET_ID,
                assetId = TON_ASSET_ID,
                currencies = any(),
                network = any(),
                xWalletId = any(),
            )
        } returns tonAsset(STALE_BALANCE, Address.Type.TonV4R2)
        givenNetworkAnswer {
            GetWalletAssets200Response(
                assets = listOf(tonAsset(STALE_BALANCE, Address.Type.TonV4R2)),
                fiatPrice = mapOf(CURRENCY to "0"),
                nextCursor = "",
            )
        }

        assertEquals("0", repository.fetchAccount(WALLET_ID, TON_ASSET_ID)?.balance?.available)
    }

    @Test
    fun `single-asset read answered for another Solana address takes the primary address's balance`() = runTest {
        givenSingleAsset(SOL_USDT_ID, solUsdt(STALE_BALANCE, SOL_OTHER_ADDRESS))
        givenNetworkAnswer {
            GetWalletAssets200Response(
                assets = listOf(solUsdt(STALE_BALANCE, SOL_OTHER_ADDRESS), solUsdt(FRESH_BALANCE, SOL_PRIMARY_ADDRESS)),
                fiatPrice = mapOf(CURRENCY to "0"),
                nextCursor = "",
            )
        }

        val account = repository.fetchAccount(WALLET_ID, SOL_USDT_ID)

        assertEquals(solAccount.id, account?.data?.id)
        assertEquals(FRESH_BALANCE, account?.balance?.available)
    }

    @Test
    fun `Solana address missing from the list holds none of the asset`() = runTest {
        givenSingleAsset(SOL_USDT_ID, solUsdt(STALE_BALANCE, SOL_OTHER_ADDRESS))
        givenNetworkAnswer {
            GetWalletAssets200Response(
                assets = listOf(solUsdt(STALE_BALANCE, SOL_OTHER_ADDRESS)),
                fiatPrice = mapOf(CURRENCY to "0"),
                nextCursor = "",
            )
        }

        assertEquals("0", repository.fetchAccount(WALLET_ID, SOL_USDT_ID)?.balance?.available)
    }

    @Test
    fun `asset list keeps the primary Solana address's row of an asset, whichever comes last`() = runTest {
        givenNetworkAnswer {
            GetWalletAssets200Response(
                assets = listOf(solUsdt(FRESH_BALANCE, SOL_PRIMARY_ADDRESS), solUsdt(STALE_BALANCE, SOL_OTHER_ADDRESS)),
                fiatPrice = mapOf(CURRENCY to "0"),
                nextCursor = "",
            )
        }

        val page = repository.fetchAccounts(WALLET_ID)

        assertEquals(listOf(FRESH_BALANCE), page.accounts.filter { it.asset.id == SOL_USDT_ID }.map { it.balance.available })
        assertEquals(FRESH_BALANCE, repository.findAccount(WALLET_ID, SOL_USDT_ID)?.balance?.available)
    }

    @Test
    fun `perps block with an amount in the asked currency is the wallet perps total`() = runTest {
        val perps = WalletPerps(WalletPerps.Status.ok, equity = "300.12", fiatPrice = mapOf(CURRENCY to "300.12"))
        givenNetworkAnswer { assetsResponse(FRESH_BALANCE, perps) }

        val page = repository.fetchAccounts(WALLET_ID)

        assertEquals(WalletPerpsTotal.Amount(BigDecimal.parseString("300.12")), page.perpsTotal)
    }

    @Test
    fun `wallet without a perps account has an empty perps total`() = runTest {
        givenNetworkAnswer { assetsResponse(FRESH_BALANCE, WalletPerps(WalletPerps.Status.none)) }

        assertEquals(WalletPerpsTotal.Empty, repository.fetchAccounts(WALLET_ID).perpsTotal)
    }

    @Test
    fun `unreadable or missing perps block leaves the perps total unavailable`() = runTest {
        givenNetworkAnswer { assetsResponse(FRESH_BALANCE, WalletPerps(WalletPerps.Status.unavailable)) }
        assertEquals(WalletPerpsTotal.Unavailable, repository.fetchAccounts(WALLET_ID).perpsTotal)

        givenNetworkAnswer { assetsResponse(FRESH_BALANCE) }
        assertEquals(WalletPerpsTotal.Unavailable, repository.fetchAccounts(WALLET_ID).perpsTotal)
    }

    @Test
    fun `wallet totals read the total and the perps without saving the assets cache`() = runTest {
        val perps = WalletPerps(WalletPerps.Status.ok, equity = "5.11", fiatPrice = mapOf(CURRENCY to "5.11"))
        givenNetworkAnswer { assetsResponse(FRESH_BALANCE, perps).copy(fiatPrice = mapOf(CURRENCY to "81.6")) }

        val totals = repository.fetchWalletTotals(WALLET_ID, CURRENCY)

        assertEquals(BigDecimal.parseString("81.6"), totals.total)
        assertEquals(WalletPerpsTotal.Amount(BigDecimal.parseString("5.11")), totals.perpsTotal)
        coVerify(exactly = 0) { jsonCacheRepository.save(any(), any(), any(), any()) }
    }

	@Test
	fun `separate token quote is absent when response only has balance currency`() = runTest {
		givenNetworkAnswer {
			assetsResponse(FRESH_BALANCE).copy(assets = listOf(tonAsset(FRESH_BALANCE).copy(
				price = AssetPrice(prices = mapOf(CURRENCY to 2.0)),
			)))
		}

		val account = repository.fetchAccounts(WALLET_ID, currency = CURRENCY, priceCurrency = "EUR").accounts.single()

		assertEquals(CURRENCY, account.rate?.currencyCode)
		assertNull(account.tokenPriceRate)
		val cached = repository.findAccount(WALLET_ID, TON_ASSET_ID, currencyOverride = CURRENCY)
		assertEquals(FRESH_BALANCE, cached?.balance?.available)
		assertEquals(CURRENCY, cached?.tokenPriceRate?.currencyCode)
		verify(exactly = 1) {
			api.multichain.wallets.getWalletAssets(
				walletId = WALLET_ID, currencies = listOf(CURRENCY, "EUR"), assetIds = any(),
				capabilities = any(), chain = any(), network = any(), search = any(),
				availableOnly = any(), showHidden = any(), showAll = any(), verifiedOnly = any(),
				hideDust = any(), limit = any(), cursor = any(), xWalletId = any(),
			)
		}
	}

	@Test
	fun `different price currencies do not reuse cached account quotes`() = runTest {
		givenNetworkAnswer {
			assetsResponse(FRESH_BALANCE).copy(assets = listOf(tonAsset(FRESH_BALANCE).copy(
				price = AssetPrice(prices = mapOf(CURRENCY to 2.0, "EUR" to 3.0, "GBP" to 4.0)),
			)))
		}

		val eur = repository.fetchAccounts(WALLET_ID, currency = CURRENCY, priceCurrency = "EUR").accounts.single()
		val gbp = repository.fetchAccounts(WALLET_ID, currency = CURRENCY, priceCurrency = "GBP").accounts.single()

		assertEquals("EUR", eur.tokenPriceRate?.currencyCode)
		assertEquals("GBP", gbp.tokenPriceRate?.currencyCode)
	}

	@Test
	fun `page keys preserve single currency compatibility and isolate quote currencies`() {
		fun key(priceCurrency: String? = null): String {
			val args = WalletAssetsQuery(WALLET_ID, CURRENCY, verifiedOnly = false, hideDust = false)
			return walletAssetsCacheKey(
				walletId = args.walletId, currency = args.currency, availableOnly = false,
				showHidden = false, showAll = false, query = null, network = null,
				capabilities = null, verifiedOnly = false, hideDust = false,
				priceCurrency = priceCurrency ?: CURRENCY,
			)
		}

		assertEquals(key(), key(CURRENCY))
		assertNotEquals(key(), key("EUR"))
		assertNotEquals(key("EUR"), key("GBP"))
	}

	@Test
	fun `single currency account fetch does not replace cached page quote`() = runTest {
		val quoted = tonAsset(STALE_BALANCE).copy(price = AssetPrice(prices = mapOf(CURRENCY to 2.0, "EUR" to 3.0)))
		val response = assetsResponse(STALE_BALANCE).copy(assets = listOf(quoted))
		givenNetworkAnswer { response }
		coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } returns JsonResponseCache.encode(response)
		givenSingleAsset(TON_ASSET_ID, tonAsset(FRESH_BALANCE))

		repository.fetchAccounts(WALLET_ID, currency = CURRENCY, priceCurrency = "EUR")
		repository.findAccount(WALLET_ID, TON_ASSET_ID, forceRefresh = true)
		val cached = repository.getCachedAccounts(WALLET_ID, currency = CURRENCY, priceCurrency = "EUR", preferFetchedAccounts = true)

		assertEquals("EUR", cached?.accounts?.single()?.tokenPriceRate?.currencyCode)
		assertEquals(STALE_BALANCE, cached?.accounts?.single()?.balance?.available)
	}

    private fun givenSingleAssetFailure() {
        every {
            api.multichain.wallets.getWalletAsset(
                walletId = WALLET_ID,
                assetId = TON_ASSET_ID,
                currencies = any(),
                network = any(),
                xWalletId = any(),
            )
        } throws IllegalStateException("offline")
    }

    private fun givenSingleAsset(assetId: String, asset: Asset) {
        every {
            api.multichain.wallets.getWalletAsset(
                walletId = WALLET_ID,
                assetId = assetId,
                currencies = any(),
                network = any(),
                xWalletId = any(),
            )
        } returns asset
    }

    private fun givenNetworkBalance(balance: String) {
        givenNetworkAnswer { assetsResponse(balance) }
    }

    private fun givenNetworkAnswer(answer: () -> GetWalletAssets200Response) {
        every {
            api.multichain.wallets.getWalletAssets(
                walletId = WALLET_ID,
                currencies = any(),
                assetIds = any(),
                capabilities = any(),
                chain = any(),
                network = any(),
                search = any(),
                availableOnly = any(),
                showHidden = any(),
                showAll = any(),
                verifiedOnly = any(),
                hideDust = any(),
                limit = any(),
                cursor = any(),
                xWalletId = any(),
            )
        } answers { answer() }
    }

    private fun givenDiskBalance(balance: String) {
        coEvery { jsonCacheRepository.getJson(any(), any(), WALLET_ID) } returns JsonResponseCache.encode(assetsResponse(balance))
    }

    private fun assetsResponse(balance: String, perps: WalletPerps? = null) = GetWalletAssets200Response(
        assets = listOf(tonAsset(balance)),
        fiatPrice = mapOf(CURRENCY to "0"),
        nextCursor = "",
        perps = perps,
    )

    private fun tonAsset(balance: String, type: Address.Type = Address.Type.TonV5R1) = Asset(
        asset = AssetInfo(
            assetId = TON_ASSET_ID,
            name = "Gram",
            symbol = "GRAM",
            decimals = 9,
            image = "",
            verification = AssetInfo.Verification.whitelist,
        ),
        address = tonAccount.displayAddress,
        price = AssetPrice(),
        isHidden = false,
        balance = balance,
        type = type.id,
    )

    private fun solUsdt(balance: String, address: String) = Asset(
        asset = AssetInfo(
            assetId = SOL_USDT_ID,
            name = "Tether USD",
            symbol = "USDT",
            decimals = 6,
            image = "",
            verification = AssetInfo.Verification.whitelist,
        ),
        address = address,
        price = AssetPrice(),
        isHidden = false,
        balance = balance,
    )

    private fun unknownChainAsset() = Asset(
        asset = AssetInfo(
            assetId = UNKNOWN_CHAIN_ASSET_ID,
            name = "New Chain",
            symbol = "NEW",
            decimals = 9,
            image = "",
            verification = AssetInfo.Verification.whitelist,
        ),
        address = "new-chain-address",
        price = AssetPrice(),
        isHidden = false,
        balance = FRESH_BALANCE,
        type = "newchain",
    )

    private companion object {
        const val WALLET_ID = "wallet"
        const val CURRENCY = "USD"
        const val TON_ASSET_ID = "ton/mainnet/coin"
        const val UNKNOWN_CHAIN_ASSET_ID = "newchain/mainnet/coin"
        const val FRESH_BALANCE = "9646914362"
        const val STALE_BALANCE = "2255441000"
        const val SOL_USDT_ID = "sol/mainnet/spl/Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB"
        const val SOL_PRIMARY_ADDRESS = "hfwtABKJqoX8bd6ZVVz1jyCWBhuvJwEgAR1B2Ja16q2"
        const val SOL_OTHER_ADDRESS = "DnDTdBWznEGtmtvjTbsD5eBJgseqfbA74K4fPaWQxTuv"
    }
}
