package com.tonapps.tonkeeper.ui.screen.settings.currency

import android.app.Application
import com.tonapps.blockchain.model.legacy.WalletCurrency
import com.tonapps.blockchain.ton.TonNetwork
import com.tonapps.tonkeeper.ui.base.BaseWalletVM
import com.tonapps.tonkeeper.ui.screen.settings.currency.list.Item
import com.tonapps.tonkeeper.worker.TotalBalancesWorker
import com.tonapps.uikit.list.ListCell
import com.tonapps.wallet.api.API
import com.tonapps.wallet.api.entity.CurrencyEntity
import com.tonapps.wallet.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart

class CurrencyViewModel(
	app: Application,
	private val settings: SettingsRepository,
	private val api: API,
): BaseWalletVM(app) {

	private val remoteCurrenciesFlow: Flow<List<CurrencyEntity>> = flow {
		emit(api.getCurrencies(TonNetwork.MAINNET, settings.getLocale(), null))
	}.catch {
		emit(emptyList())
	}.onStart {
		emit(emptyList())
	}.flowOn(Dispatchers.IO)

	val searchQuery = MutableStateFlow("")
	val pricePicker = MutableStateFlow(false)
	val currencyFlow = settings.currencyFlow
	val priceCurrencyFlow = settings.tokenPriceCurrencyFlow
	val overrideFlow = settings.tokenPriceCurrencyOverrideFlow
	val precisionFlow = settings.tokenPricePrecisionFlow

	val uiItemsFlow: Flow<List<Item>> = combine(
		remoteCurrenciesFlow, settings.currencyFlow, settings.tokenPriceCurrencyOverrideFlow, searchQuery, pricePicker
	) { currencies, balance, selected, query, price ->
		buildUiItems(currencies, if (price) selected ?: balance else balance, query, price, selected == null)
	}

	fun selectCurrency(entity: CurrencyEntity): Boolean {
		if (pricePicker.value) {
			settings.tokenPriceCurrencyOverride = if (entity.code.isEmpty()) null else entity.asWalletCurrency() ?: return false
			return false
		}
		val currency = entity.asWalletCurrency() ?: return false
		if (currency == settings.currency) return false
		settings.currency = currency
		TotalBalancesWorker.run(context)
		return true
	}

	fun selectPrecision(value: Int?) {
		settings.tokenPricePrecision = value
	}

	private fun buildUiItems(
		currencies: List<CurrencyEntity>,
		selected: WalletCurrency,
		query: String,
		price: Boolean,
		linked: Boolean,
	): List<Item> {
		val rows = currencies.mapNotNull { entity ->
			entity.asWalletCurrency()?.let { currency -> entity to currency }
		}.toMutableList()
		if (rows.none { (_, currency) -> currency == selected }) {
			rows.add(0, selected.asCurrencyEntity() to selected)
		}
		val filtered = rows.filter { (entity, _) ->
			entity.code.contains(query, ignoreCase = true) ||
				entity.name.contains(query, ignoreCase = true) ||
				entity.symbol?.contains(query, ignoreCase = true) == true
		}
		val linkedName = context.getString(com.tonapps.wallet.localization.Localization.currency_follow_balance)
		val showLinked = price && (query.isEmpty() || linkedName.contains(query, ignoreCase = true))
		val count = filtered.size + if (showLinked) 1 else 0
		val items = mutableListOf<Item>()
		if (showLinked) {
			items.add(Item(CurrencyEntity(code = "", name = linkedName, image = null, symbol = null, type = CurrencyEntity.TYPE_FIAT), linked, ListCell.getPosition(count, 0)))
		}
		filtered.forEachIndexed { index, (entity, currency) ->
			items.add(Item(entity, (!price || !linked) && currency == selected, ListCell.getPosition(count, index + if (showLinked) 1 else 0)))
		}
		return items
	}
}

private fun CurrencyEntity.asWalletCurrency(): WalletCurrency? {
	return if (isFiat) {
		WalletCurrency.fiatOrNull(code)
	} else {
		WalletCurrency.of(code)
	}
}

private fun WalletCurrency.asCurrencyEntity(): CurrencyEntity {
	return CurrencyEntity(
		code = code,
		name = title,
		image = null,
		symbol = null,
		type = when {
			isFiat -> CurrencyEntity.TYPE_FIAT
			else -> CurrencyEntity.TYPE_CRYPTO
		},
	)
}
