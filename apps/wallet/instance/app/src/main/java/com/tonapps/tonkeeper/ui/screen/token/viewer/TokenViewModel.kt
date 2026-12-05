package com.tonapps.tonkeeper.ui.screen.token.viewer

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.tonapps.async.Async
import com.tonapps.blockchain.contract.Blockchain
import com.tonapps.blockchain.ton.contract.BaseWalletContract
import com.tonapps.blockchain.ton.contract.WalletVersion
import com.tonapps.blockchain.ton.extensions.toAccountId
import com.tonapps.icu.Coins
import com.tonapps.icu.CurrencyFormatter
import com.tonapps.icu.Formatter
import com.tonapps.tonkeeper.core.history.ActionOptions
import com.tonapps.tonkeeper.core.history.HistoryHelper
import com.tonapps.tonkeeper.core.history.list.item.HistoryItem
import com.tonapps.wallet.data.tx.TransactionManager
import com.tonapps.tonkeeper.ui.base.BaseWalletVM
import com.tonapps.tonkeeper.ui.screen.token.viewer.list.Item
import com.tonapps.deposit.usecase.emulation.EmulationUseCase
import com.tonapps.deposit.usecase.emulation.Trc20TransferDefaultFees
import com.tonapps.uikit.list.ListCell
import com.tonapps.wallet.api.API
import com.tonapps.wallet.data.multichain.legacy.LegacySwapAccounts
import com.tonapps.wallet.api.entity.ChartEntity
import com.tonapps.wallet.api.entity.EthenaEntity
import com.tonapps.blockchain.model.legacy.TokenEntity
import com.tonapps.wallet.data.account.AccountRepository
import com.tonapps.blockchain.model.legacy.WalletEntity
import com.tonapps.wallet.data.battery.BatteryRepository
import com.tonapps.blockchain.model.legacy.WalletCurrency
import com.tonapps.blockchain.model.legacy.WalletType
import com.tonapps.wallet.data.events.EventsRepository
import com.tonapps.wallet.data.rates.RatesRepository
import com.tonapps.wallet.data.rates.entity.RatesEntity
import com.tonapps.wallet.data.settings.SettingsRepository
import com.tonapps.wallet.data.token.TokenRepository
import com.tonapps.wallet.data.token.entities.AccountTokenEntity
import com.tonapps.wallet.localization.Localization
import io.tonapi.models.AccountEvent
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import uikit.chart.ChartPeriod
import uikit.chart.ChartPoint

// TODO Refactor this class
@OptIn(ExperimentalCoroutinesApi::class)
class TokenViewModel(
    app: Application,
    private val wallet: WalletEntity,
    private val tokenAddress: String,
    private val rawUsde: Boolean,
    private val tokenRepository: TokenRepository,
    private val settingsRepository: SettingsRepository,
    private val accountRepository: AccountRepository,
    private val api: API,
    private val eventsRepository: EventsRepository,
    private val historyHelper: HistoryHelper,
    private val batteryRepository: BatteryRepository,
    private val ratesRepository: RatesRepository,
    private val transactionManager: TransactionManager,
    private val emulationUseCase: EmulationUseCase,
    private val legacySwapAccounts: LegacySwapAccounts,
) : BaseWalletVM(app) {

    val burnAddress: String by lazy {
        api.getBurnAddress()
    }

    val installId: String
        get() = settingsRepository.installId

    var tronAddress: String? = null
        private set

    val usdeDisabled: Boolean
        get() = api.getConfig(wallet.network).flags.disableUsde

	private val balanceFlow = MutableStateFlow<Pair<WalletCurrency, List<AccountTokenEntity>>?>(null)
	val tokensFlow = balanceFlow.filterNotNull().map { it.second }
	private val balanceDataFlow = balanceFlow.filterNotNull().flatMapLatest { (currency, list) ->
		val token = list.first { it.address == tokenAddress }
		val staked = list.firstOrNull { it.isTsUSDe }
		combine(
			optionalDataFlow { ratesRepository.getRates(wallet.network, currency, listOfNotNull(token.address, staked?.address)) },
			optionalDataFlow {
				if (!rawUsde && token.isUSDe) {
					tokenRepository.getEthena(wallet.accountId, wallet.id, refresh = !usdeDisabled)
				} else {
					null
				}
			},
		) { rates, ethena -> Triple(currency to list, rates, ethena) }
	}

    val tokenFlow =
        tokensFlow.map { it.firstOrNull { token -> token.address == tokenAddress } }.filterNotNull()

    private val _uiItemsFlow = MutableStateFlow<List<Item>?>(null)
    val uiItemsFlow = _uiItemsFlow.asStateFlow().filterNotNull()

    private val _uiHistoryFlow =
        MutableStateFlow<MutableList<HistoryItem>>(mutableListOf(HistoryItem.Loader(0, 0)))
    val uiHistoryFlow = _uiHistoryFlow.asStateFlow().filterNotNull()

    private data class PriceData(
        val currency: WalletCurrency,
        val period: ChartPeriod,
        val rate: Coins?,
        val diff24h: String,
        val diff7d: String,
        val chart: List<ChartEntity>,
    )

    private val chartPeriodFlow = MutableStateFlow(settingsRepository.chartPeriod)
    private val priceFlow = combine(tokenFlow, settingsRepository.tokenPriceCurrencyFlow, chartPeriodFlow) { token, currency, period ->
        Triple(token, currency, period)
    }.onEach {
        clearPrices()
    }.flatMapLatest { (token, currency, period) ->
        flow {
            emit(PriceData(currency, period, null, "", "", emptyList()))
            val rates = runCatching { api.getRates(wallet.network, currency.code, listOf(token.address)) }.getOrNull()
            val quote = rates?.get(token.address)
            val rate = quote?.prices?.get(currency.code)?.let { runCatching { Coins.of(BigDecimal(it)) }.getOrNull() }
            val chart = if (rate != null && !token.isStable && !token.isUsdt && !token.isTrc20 && !token.isUSDe) {
                runCatching { loadChart(token, currency, period) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            emit(PriceData(currency, period, rate, quote?.diff24h?.get(currency.code) ?: "", quote?.diff7d?.get(currency.code) ?: "", chart))
        }.flowOn(Dispatchers.IO)
    }

    private val scope = viewModelScope + Async.ioContext()

	private val trc20TransferDefaultFeesFlow =
		combine(tokenFlow, settingsRepository.currencyFlow) { token, currency -> token to currency }
			.flatMapLatest { (token, currency) ->
				optionalDataFlow {
					if (token.isTrc20) emulationUseCase.getTrc20TransferDefaultFees(wallet, currency) else null
				}
			}.flowOn(Dispatchers.IO)

    init {
		viewModelScope.launch(Dispatchers.IO) {
			settingsRepository.currencyFlow.collectLatest { currency ->
				_uiItemsFlow.value = _uiItemsFlow.value?.map { item ->
					when (item) {
						is Item.Balance -> item.copy(fiat = "")
						is Item.EthenaBalance -> item.copy(fiatFormat = "")
						else -> item
					}
				}
				getData(currency = currency)
			}
		}

        transactionManager.eventsFlow(wallet).collectFlow {
            getData(true)
        }

        combine(
			balanceDataFlow,
            priceFlow,
            settingsRepository.walletPrefsChangedFlow,
			combine(trc20TransferDefaultFeesFlow, settingsRepository.batteryFeeEnabledFlow, settingsRepository.tokenPricePrecisionFlow) { fees, _, precision -> fees to precision }
		) { (balance, rates, ethena), price, _, (trc20DefaultFees, precision) ->
			val (balanceCurrency, list) = balance
			val token = list.firstOrNull { it.address == tokenAddress } ?: return@combine
            buildItems(
                token,
                list,
				balanceCurrency,
                price,
				rates,
				ethena,
                trc20DefaultFees,
                precision
            )
        }.launchIn(scope)
    }

	private suspend fun getData(refresh: Boolean = false, currency: WalletCurrency = settingsRepository.currency) {
		try {
			val list = tokenRepository.get(currency, wallet.accountId, wallet.network, refresh = refresh)
			val token = list?.firstOrNull { it.address == tokenAddress }
			if (currency != settingsRepository.currency) return
			if (list == null || token == null) {
				setHistoryLoadError()
				return
			}
			if (token.token.blockchain === Blockchain.TRON) tronAddress = accountRepository.getTronAddressOrNull(wallet.id)
			if (currency != settingsRepository.currency) return
			balanceFlow.value = currency to list
			loadHistory(token)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			if (currency == settingsRepository.currency) setHistoryLoadError()
		}
	}

    fun setChartPeriod(period: ChartPeriod) {
        if (period == chartPeriodFlow.value) return
		clearPrices(period)
        settingsRepository.chartPeriod = period
        chartPeriodFlow.value = period
    }

	private fun clearPrices(period: ChartPeriod = chartPeriodFlow.value) {
        _uiItemsFlow.value = _uiItemsFlow.value?.mapNotNull { item ->
            when (item) {
				is Item.Chart -> item.copy(data = emptyList(), fiatPrice = "", rateNow = null, rateDiff24h = "", delta = "", period = period)
                is Item.EthenaBalance -> item.copy(fiatRate = null, rateDiff24h = null)
                else -> item
            }
        }
    }

    fun loadMore() {
        if (isLoading()) {
            return
        }

        tokenFlow.take(1).collectFlow { token ->
            val lastLt = lastLt() ?: return@collectFlow
            val oldValues = _uiHistoryFlow.value
            _uiHistoryFlow.value = historyHelper.withLoadingItem(oldValues).toMutableList()
            loadHistory(token, lastLt)
        }
    }

    private suspend fun hasW5(): Boolean {
        if (wallet.version == WalletVersion.V5R1) {
            return true
        } else if (wallet.type == WalletType.Watch || wallet.type == WalletType.Lockup || wallet.type == WalletType.Ledger) {
            return true
        }
        val w5Contact = BaseWalletContract.create(wallet.publicKey, "v5r1", wallet.network)
        val accountId = w5Contact.address.toAccountId()
        return accountRepository.getWalletByAccountId(accountId, wallet.network) != null
    }

    private suspend fun buildItems(
        token: AccountTokenEntity,
        tokens: List<AccountTokenEntity>,
		balanceCurrency: WalletCurrency,
        price: PriceData,
		rates: RatesEntity?,
        ethena: EthenaEntity?,
        trc20DefaultFees: Trc20TransferDefaultFees?,
        precision: Int?,
    ) {
		if (balanceCurrency != settingsRepository.currency) return
		val currency = balanceCurrency.code
        val items = mutableListOf<Item>()
        val priceRate = price.rate.takeIf {
            price.currency == settingsRepository.tokenPriceCurrency && price.period == chartPeriodFlow.value
        }

		var headerBalance: Coins? = token.balance.uiBalance
		val balanceItems = mutableListOf<Item.EthenaBalance>()
		val balanceRates = rates?.takeIf { it.hasToken(token.address) || it.currencyCode == token.address }

		if (token.isUSDe && !rawUsde) {
			val staked = tokens.firstOrNull { it.isTsUSDe }
			val stakedBalance = staked?.balance?.value ?: Coins.ZERO
			val stonfiBalance = if (stakedBalance.isZero) {
				Coins.ZERO
			} else {
				val from = WalletCurrency.TS_USDE_TON_ETHENA
				val to = WalletCurrency.USDE_TON_ETHENA
				rates?.takeIf {
					(it.baseCurrency == from || it.rateValue(from.tokenQuery).isPositive) &&
						(it.baseCurrency == to || it.rateValue(to.tokenQuery).isPositive)
				}?.convert(from, stakedBalance, to)
			}
			headerBalance = stonfiBalance?.let { token.balance.uiBalance + it }

            balanceItems.add(
                Item.EthenaBalance(
                    position = ListCell.Position.SINGLE,
                    wallet = wallet,
                    staked = false,
                    balance = token.balance.value,
                    balanceFormat = CurrencyFormatter.format(
                        value = token.balance.value,
                        compact = true,
                    ),
                    fiatFormat = CurrencyFormatter.format(currency, token.fiat, compact = true),
                    fiatRate = priceRate?.let {
                        if (precision == null) CurrencyFormatter.format(price.currency.code, it, compact = true)
                        else CurrencyFormatter.formatTokenPrice(price.currency.code, it.value, precision)
                    },
                    rateDiff24h = priceRate?.let { price.diff7d },
                    verified = token.token.verification == TokenEntity.Verification.whitelist,
                    hiddenBalance = settingsRepository.hiddenBalances,
                )
            )

			val hasStonfiMethod = ethena?.methods?.any { it.type == EthenaEntity.Method.Type.STONFI } == true
			if (hasStonfiMethod || !stakedBalance.isZero) {
                balanceItems.add(
                    Item.EthenaBalance(
                        position = ListCell.Position.SINGLE,
                        wallet = wallet,
                        staked = true,
						methodType = EthenaEntity.Method.Type.STONFI,
						showApy = hasStonfiMethod && !usdeDisabled,
						title = ethena?.about?.stakeTitle,
						apyText = ethena?.about?.stakeDescription,
						balance = stonfiBalance ?: stakedBalance,
						balanceFormat = if (stonfiBalance != null) {
							CurrencyFormatter.format(value = stonfiBalance, compact = true)
						} else {
							CurrencyFormatter.formatFull(WalletCurrency.TS_USDE_TON_ETHENA.code, stakedBalance, WalletCurrency.TS_USDE_TON_ETHENA.decimals)
						},
						fiatFormat = stonfiBalance?.let { balance -> balanceRates?.convert(token.address, balance) }
							?.let { CurrencyFormatter.format(currency, it, compact = true) }.orEmpty(),
                        hiddenBalance = settingsRepository.hiddenBalances,
                    )
                )
            }
        }

        val sortedBalanceItems = balanceItems.mapIndexed { index, item ->
            item.copy(position = ListCell.getPosition(balanceItems.size, index))
        }

		val headerFiat = headerBalance?.let { balance ->
			balanceRates?.convert(token.address, balance)
				?: token.fiat.takeIf { balance == token.balance.uiBalance && token.fiatCurrency == balanceCurrency }
		}

		val batteryDisabled = api.getConfig(wallet.network).flags.disableBattery || !settingsRepository.isBatteryFeeEnabled
        val totalAvailableTransfers = if (batteryDisabled) {
            trc20DefaultFees?.trxFee?.availableTransfers
        } else {
            trc20DefaultFees?.totalAvailableTransfers
        }

        items.add(
            Item.Balance(
				balance = headerBalance?.let { CurrencyFormatter.formatFull(token.symbol, it, token.decimals) } ?: "-",
				fiat = headerFiat?.let { CurrencyFormatter.format(currency, it) }.orEmpty(),
                iconUri = token.imageUri,
                hiddenBalance = settingsRepository.hiddenBalances,
                showNetwork = token.isUsdt || token.isTrc20,
                blockchain = token.token.blockchain,
                wallet = wallet,
                availableTransfers = if (token.isTrc20) {
                    totalAvailableTransfers
                } else {
                    null
                }
            )
        )
        items.add(
            Item.Actions(
                swapUri = api.getConfig(wallet.network).swapUri,
                legacyTronSwap = token.isTrc20 && legacySwapAccounts.find(wallet.id) != null,
                swapDisabled = api.getConfig(wallet.network).flags.disableSwap || ((token.isUSDe || token.isTsUSDe) && usdeDisabled),
                tronTransfersDisabled = token.isTrc20 && trc20DefaultFees != null && totalAvailableTransfers == 0,
                token = token.balance.token,
                wallet = wallet,
            )
        )

        if (balanceItems.isNotEmpty()) {
            items.addAll(sortedBalanceItems)
            if (!rawUsde && token.isUSDe && usdeDisabled) {
                items.add(Item.Space)
            }
        }

        if (token.isUSDe && !usdeDisabled && !rawUsde) {
            ethena?.methods?.let { methods ->
                items.add(Item.Space)
                for ((index, method) in methods.withIndex()) {
                    val position = ListCell.getPosition(methods.size, index)
                    items.add(
                        Item.EthenaMethod(
                            position = position,
                            wallet = wallet,
                            methodType = method.type,
                            url = method.depositUrl,
                            name = method.name,
                            apy = CurrencyFormatter.formatPercent(method.apy)
                        )
                    )
                }
            }

            ethena?.about?.let {
                items.add(Item.AboutEthena(description = it.description, url = it.aboutUrl))
            }
        }

        if (token.isUsdt && !wallet.isW5 && !wallet.isWalletTg && wallet.hasPrivateKey && !api.getConfig(wallet.network).flags.disableGasless && settingsRepository.isUSDTW5(
                wallet.id
            )
        ) {
            items.add(
                Item.W5Banner(
                    wallet = wallet, addButton = !hasW5()
                )
            )
        }

        if (wallet.hasPrivateKey && token.isTrc20 && trc20DefaultFees != null && totalAvailableTransfers == 0) {
            items.add(
                Item.TronBanner(
                    wallet = wallet,
                    onlyTrx = batteryDisabled,
                    trxAmountFormat = CurrencyFormatter.format(
                        TokenEntity.TRX.symbol, trc20DefaultFees.trxFee.amount
                    ),
                    trxBalanceFormat = CurrencyFormatter.format(
                        TokenEntity.TRX.symbol, trc20DefaultFees.trxFee.balance
                    )
                )
            )
        }

		if (!token.isUsdt && !token.isTrc20 && !token.isUSDe) {
			val charts = if (priceRate == null) emptyList() else price.chart
            val priceCurrency = price.currency.code
			val fiatPrice = priceRate?.let { CurrencyFormatter.formatTokenPrice(priceCurrency, it.value, precision) } ?: ""
            val rateDiff24h: String
            val delta: CharSequence
			if (priceRate == null || charts.size <= 2) {
				rateDiff24h = if (priceRate == null) "" else price.diff24h
                delta = ""
            } else {
                val maxPrice = charts.maxOf { it.price }
                val minPrice = charts.minOf { it.price }
                val firstFiatPrice = priceRate.toFloat()
                val lastFiatPrice = charts.first().price
                val priceDelta: Coins
                val growPercent: Float
                if (maxPrice == minPrice || firstFiatPrice == 0f) {
                    priceDelta = Coins.ZERO
                    growPercent = 0f
                } else {
                    priceDelta = Coins.of(firstFiatPrice - lastFiatPrice, token.decimals)
                    growPercent = (firstFiatPrice - lastFiatPrice) / firstFiatPrice * 100
                }
                delta = CurrencyFormatter.formatFiat(priceCurrency, priceDelta)
                rateDiff24h = Formatter.percent(growPercent)
            }
            items.add(
                Item.Chart(
                    data = charts.map { ChartPoint(date = it.date, price = it.price) },
                    square = price.period == ChartPeriod.hour,
                    period = price.period,
                    fiatPrice = fiatPrice,
                    rateDiff24h = rateDiff24h,
                    delta = delta,
                    currency = price.currency,
                    rateNow = priceRate,
                    precision = precision,
                )
            )
        }

		if (balanceCurrency != settingsRepository.currency || price.currency != settingsRepository.tokenPriceCurrency || price.period != chartPeriodFlow.value || precision != settingsRepository.tokenPricePrecision) return
        _uiItemsFlow.value = items
    }

    private suspend fun loadHistory(
        token: AccountTokenEntity, beforeLt: Long? = null
    ) = withContext(Dispatchers.IO) {
		try {
			if (token.token.blockchain === Blockchain.TRON) {
				loadTronHistory(beforeLt)
			} else {
				loadTonHistory(token, beforeLt)
			}
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			setHistoryLoadError()
		}
    }

    private suspend fun loadTonHistory(
        token: AccountTokenEntity, beforeLt: Long? = null
    ) = withContext(Dispatchers.IO) {
        val accountEvents =
            eventsRepository.loadForToken(token.address, wallet.accountId, wallet.network, beforeLt)
				?: return@withContext setHistoryLoadError()
        val walletEventItems = mapping(wallet, accountEvents.events)
        if (beforeLt == null) {
            if (walletEventItems.isNotEmpty()) {
                setEvents(walletEventItems)
            } else {
                setEmptyEvents()
            }
        } else {
            val events =
                _uiHistoryFlow.value.filter { it !is HistoryItem.Loader && it !is HistoryItem.Empty } + walletEventItems
            if (events.isNotEmpty()) {
                setEvents(events.distinctBy { it.uniqueId })
            } else {
                setEmptyEvents()
            }
        }
    }

    private suspend fun loadTronHistory(
        beforeLt: Long? = null
    ) = withContext(Dispatchers.IO) {
		val address = tronAddress ?: run {
			if (beforeLt == null) setEmptyEvents() else setHistoryLoadError()
			return@withContext
		}

        val tronEvents = eventsRepository.loadTronEvents(address, wallet.id, beforeLt)
			?: return@withContext setHistoryLoadError()
        val walletEventItems = historyHelper.tronMapping(
            wallet = wallet,
            tronAddress = address,
            events = tronEvents,
            options = ActionOptions(
                safeMode = settingsRepository.isSafeModeEnabled(wallet.id, wallet.network),
                hiddenBalances = settingsRepository.hiddenBalances,
            )
        )

        if (beforeLt == null) {
            if (walletEventItems.isNotEmpty()) {
                setEvents(walletEventItems)
            } else {
                setEmptyEvents()
            }
        } else {
            val events =
                _uiHistoryFlow.value.filter { it !is HistoryItem.Loader && it !is HistoryItem.Empty } + walletEventItems
            if (events.isNotEmpty()) {
                setEvents(events.distinctBy { it.uniqueId })
            } else {
                setEmptyEvents()
            }
        }
    }

    private suspend fun mapping(
        wallet: WalletEntity, events: List<AccountEvent>
    ): List<HistoryItem> {
        return historyHelper.mapping(
            wallet = wallet, events = events, options = ActionOptions(
                safeMode = settingsRepository.isSafeModeEnabled(wallet.id, wallet.network),
                hiddenBalances = settingsRepository.hiddenBalances,
            )
        )
    }

    private fun setEvents(
        items: List<HistoryItem>
    ) {
        _uiHistoryFlow.value = historyHelper.groupByDate(items).toMutableList()
    }

    private fun setEmptyEvents() {
        _uiHistoryFlow.value = mutableListOf(HistoryItem.Empty(context, Localization.empty_history))
    }

	private fun setHistoryLoadError() {
		_uiHistoryFlow.update { history ->
			if (history.none { it is HistoryItem.Loader }) return@update history
			history.filterNot { it is HistoryItem.Loader }.toMutableList().ifEmpty {
				mutableListOf(HistoryItem.Empty(context, Localization.error))
			}
		}
	}

    private fun foundLastItem(): HistoryItem.Event? {
        return _uiHistoryFlow.value.lastOrNull { it is HistoryItem.Event } as? HistoryItem.Event
    }

    private fun isLoading(): Boolean {
        return _uiHistoryFlow.value.lastOrNull { it is HistoryItem.Loader } != null
    }

    private fun lastLt(): Long? {
        val item = foundLastItem() ?: return null
        if (item.lt > 0) {
            return item.lt
        }
        return null
    }

    private suspend fun loadChart(
        token: AccountTokenEntity, currency: WalletCurrency, period: ChartPeriod
    ): List<ChartEntity> = withContext(Dispatchers.IO) {
        val end = System.currentTimeMillis() / 1000
        val duration = when (period) {
            ChartPeriod.hour -> 60L * 60
            ChartPeriod.day -> 60L * 60 * 24
            ChartPeriod.week -> 60L * 60 * 24 * 7
            ChartPeriod.month -> 60L * 60 * 24 * 30
            ChartPeriod.halfYear -> 60L * 60 * 24 * 30 * 6
            ChartPeriod.year -> 60L * 60 * 24 * 365
        }
        api.loadChart(token.address, currency.code, end - duration, end)
    }
}
