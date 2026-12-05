package com.tonapps.wallet.data.settings

import android.content.Context
import android.content.SharedPreferences
import com.tonapps.blockchain.model.legacy.WalletCurrency
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TokenPriceSettingsTest {
	@Test
	fun preferencesSurviveRecreationAndCanFollowBalanceAgain() {
		val values = mutableMapOf<String, Any>("currency_code" to "EUR")
		val prefs = mockk<SharedPreferences>(relaxed = true)
		val editor = mockk<SharedPreferences.Editor>(relaxed = true)
		every { prefs.edit() } returns editor
		every { prefs.getString(any(), any()) } answers { values[firstArg()] as? String ?: secondArg() }
		every { prefs.getBoolean(any(), any()) } answers { values[firstArg()] as? Boolean ?: secondArg() }
		every { prefs.getInt(any(), any()) } answers { values[firstArg()] as? Int ?: secondArg() }
		every { editor.putString(any(), any()) } answers {
			val key = firstArg<String>()
			val value = secondArg<String?>()
			if (value == null) values.remove(key) else values[key] = value
			editor
		}
		every { editor.putBoolean(any(), any()) } answers { values[firstArg()] = secondArg<Boolean>(); editor }
		every { editor.putInt(any(), any()) } answers { values[firstArg()] = secondArg<Int>(); editor }
		every { editor.remove(any()) } answers { values.remove(firstArg<String>()); editor }
		val context = mockk<Context>(relaxed = true)
		every { context.getSharedPreferences(any(), any()) } returns prefs
		val scope = CoroutineScope(Job().apply { cancel() })
		fun repository() = SettingsRepository(scope, context, mockk(relaxed = true), mockk(relaxed = true))

		val first = repository()
		assertEquals("EUR", first.currency.code)
		assertEquals("EUR", first.tokenPriceCurrency.code)
		assertNull(first.tokenPriceCurrencyOverride)
		assertNull(first.tokenPricePrecision)
		first.useSeparateTokenPriceCurrency = true
		assertEquals("EUR", first.tokenPriceCurrency.code)
		first.useSeparateTokenPriceCurrency = false
		first.tokenPriceCurrencyOverride = WalletCurrency.USD
		assertEquals("EUR", repository().tokenPriceCurrency.code)
		first.useSeparateTokenPriceCurrency = true
		first.tokenPricePrecision = 3
		val second = repository()
		assertEquals("EUR", second.currency.code)
		assertEquals("USD", second.tokenPriceCurrency.code)
		assertEquals(3, second.tokenPricePrecision)
		second.currency = WalletCurrency.fiat("GBP")
		assertEquals("USD", second.tokenPriceCurrency.code)
		second.useSeparateTokenPriceCurrency = false
		second.tokenPricePrecision = null
		assertEquals("GBP", second.tokenPriceCurrency.code)
		val third = repository()
		assertNull(third.tokenPricePrecision)
		assertEquals("GBP", third.tokenPriceCurrency.code)
		third.useSeparateTokenPriceCurrency = true
		assertEquals("USD", third.tokenPriceCurrency.code)
	}
}
