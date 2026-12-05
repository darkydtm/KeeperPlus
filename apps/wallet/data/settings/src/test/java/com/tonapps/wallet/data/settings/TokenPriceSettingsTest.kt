package com.tonapps.wallet.data.settings

import android.content.Context
import android.content.SharedPreferences
import com.tonapps.blockchain.model.legacy.WalletCurrency
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class TokenPriceSettingsTest {
	@Test
	fun preferencesSurviveRecreationAndCanFollowBalanceAgain() {
		val values = mutableMapOf<String, Any>("currency_code" to "EUR")
		val prefs = mockk<SharedPreferences>(relaxed = true)
		val editor = mockk<SharedPreferences.Editor>(relaxed = true)
		every { prefs.edit() } returns editor
		every { prefs.getString(any(), any()) } answers { values[firstArg()] as? String ?: secondArg() }
		every { prefs.getInt(any(), any()) } answers { values[firstArg()] as? Int ?: secondArg() }
		every { prefs.getBoolean(any(), any()) } answers { values[firstArg()] as? Boolean ?: secondArg() }
		every { editor.putString(any(), any()) } answers {
			val key = firstArg<String>()
			val value = secondArg<String?>()
			if (value == null) values.remove(key) else values[key] = value
			editor
		}
		every { editor.putInt(any(), any()) } answers { values[firstArg()] = secondArg<Int>(); editor }
		every { editor.putBoolean(any(), any()) } answers { values[firstArg()] = secondArg<Boolean>(); editor }
		every { editor.remove(any()) } answers { values.remove(firstArg<String>()); editor }
		val context = mockk<Context>(relaxed = true)
		every { context.getSharedPreferences(any(), any()) } returns prefs
		val scope = CoroutineScope(Job().apply { cancel() })
		fun repository() = SettingsRepository(scope, context, mockk(relaxed = true), mockk(relaxed = true))

		values["token_price_precision"] = -1
		assertEquals(2, repository().tokenPricePrecision)
		values["token_price_precision"] = 8
		assertEquals(8, repository().tokenPricePrecision)
		values["token_price_precision"] = 9
		assertEquals(2, repository().tokenPricePrecision)
		values.remove("token_price_precision")
		val first = repository()
		assertEquals("EUR", first.tokenPriceCurrency.code)
		assertTrue(first.useBalanceCurrencyForTokenPrice)
		assertEquals(2, first.tokenPricePrecision)
		first.useBalanceCurrencyForTokenPrice = false
		first.tokenPriceCurrencyOverride = WalletCurrency.USD
		first.tokenPricePrecision = 1
		val second = repository()
		assertFalse(second.useBalanceCurrencyForTokenPrice)
		assertEquals("USD", second.tokenPriceCurrency.code)
		assertEquals(1, second.tokenPricePrecision)
		second.useBalanceCurrencyForTokenPrice = true
		second.currency = WalletCurrency.fiat("GBP")
		assertEquals("GBP", second.tokenPriceCurrency.code)
		val third = repository()
		assertTrue(third.useBalanceCurrencyForTokenPrice)
		assertEquals("GBP", third.tokenPriceCurrency.code)
		third.useBalanceCurrencyForTokenPrice = false
		assertEquals("USD", third.tokenPriceCurrency.code)
	}
}
