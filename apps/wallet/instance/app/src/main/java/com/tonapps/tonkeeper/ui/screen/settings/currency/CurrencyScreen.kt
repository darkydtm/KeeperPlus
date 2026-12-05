package com.tonapps.tonkeeper.ui.screen.settings.currency

import android.os.Bundle
import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.TextView
import com.tonapps.icu.CurrencyFormatter
import com.tonapps.uikit.list.ListCell
import kotlinx.coroutines.flow.combine
import uikit.widget.item.ItemIconView
import java.math.BigDecimal
import android.view.View
import com.tonapps.tonkeeper.ui.base.BaseWalletScreen
import com.tonapps.tonkeeper.ui.base.ScreenContext
import com.tonapps.tonkeeper.ui.screen.settings.currency.list.Adapter
import com.tonapps.tonkeeper.ui.screen.settings.currency.list.Item
import com.tonapps.tonkeeper.worker.WidgetUpdaterWorker
import com.tonapps.tonkeeperx.R
import com.tonapps.uikit.icon.UIKitIcon
import com.tonapps.wallet.api.entity.CurrencyEntity
import com.tonapps.wallet.localization.Localization
import org.koin.androidx.viewmodel.ext.android.viewModel
import uikit.base.BaseFragment
import uikit.extensions.applyNavBottomPadding
import uikit.extensions.collectFlow
import uikit.extensions.smartScrollTo
import uikit.extensions.topScrolled
import uikit.widget.HeaderView
import uikit.widget.SearchInput
import uikit.widget.SimpleRecyclerView

class CurrencyScreen: BaseWalletScreen<ScreenContext.None>(R.layout.fragment_currency, ScreenContext.None), BaseFragment.SwipeBack {

	override val fragmentName: String = "CurrencyScreen"

	override val viewModel: CurrencyViewModel by viewModel()

	private val adapter = Adapter(::selectCurrency)
	private lateinit var listView: SimpleRecyclerView
	private var initialScrollDone = false
	private var picking = false
	private lateinit var overview: LinearLayout
	private lateinit var picker: View
	private lateinit var header: HeaderView
	private lateinit var search: SearchInput

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		header = view.findViewById(R.id.header)
		header.title = getString(Localization.currency_and_precision)
		header.setIcon(UIKitIcon.ic_chevron_left_16)
		header.doOnCloseClick = { if (picking) showOverview() else finish() }
		overview = view.findViewById(R.id.overview)
		picker = view.findViewById(R.id.picker)

		search = view.findViewById(R.id.search)
		search.text = viewModel.searchQuery.value
		search.doOnTextChanged = { viewModel.searchQuery.value = it?.toString()?.trim().orEmpty() }

		listView = view.findViewById(R.id.list)
		listView.adapter = adapter
		listView.applyNavBottomPadding(listView.paddingBottom)
		collectFlow(listView.topScrolled, header::setDivider)
		val empty = view.findViewById<View>(R.id.empty)
		collectFlow(combine(viewModel.currencyFlow, viewModel.priceCurrencyFlow, viewModel.overrideFlow, viewModel.precisionFlow) { balance, price, selected, precision ->
			listOf(balance.code, price.code, selected?.code, precision?.toString())
		}) { values -> renderOverview(values) }
		collectFlow(viewModel.uiItemsFlow) { items ->
			empty.visibility = if (items.isEmpty() && viewModel.searchQuery.value.isNotEmpty()) View.VISIBLE else View.GONE
			setUiItems(items)
		}
	}

	private fun setUiItems(items: List<Item>) {
		adapter.submitList(items) {
			if (!initialScrollDone && viewModel.searchQuery.value.isEmpty() && items.size > 1) {
				val index = adapter.selectedIndex
				if (index >= 0) {
					listView.smartScrollTo(index)
					initialScrollDone = true
				}
			}
		}
	}

	private fun selectCurrency(currency: CurrencyEntity) {
		if (viewModel.selectCurrency(currency)) WidgetUpdaterWorker.update(requireContext())
		showOverview()
	}

	override fun onBackPressed(): Boolean {
		if (picking) {
			showOverview()
			return false
		}
		return super.onBackPressed()
	}

	private fun showOverview() {
		picking = false
		picker.visibility = View.GONE
		overview.visibility = View.VISIBLE
		header.title = getString(Localization.currency_and_precision)
	}

	private fun showPicker(price: Boolean) {
		picking = true
		initialScrollDone = false
		viewModel.pricePicker.value = price
		search.text = ""
		viewModel.searchQuery.value = ""
		overview.visibility = View.GONE
		picker.visibility = View.VISIBLE
		header.title = getString(if (price) Localization.token_price_currency else Localization.balance_currency)
	}

	private fun renderOverview(values: List<String?>) {
		val balance = values[0] ?: return
		val price = values[1] ?: return
		val precision = values[3]?.toInt()
		overview.removeAllViews()
		fun row(title: Int, description: String, index: Int, click: () -> Unit) {
			val item = ItemIconView(requireContext())
			item.text = getString(title)
			item.description = description
			item.position = ListCell.getPosition(3, index)
			item.setOnClickListener { click() }
			overview.addView(item)
		}
		row(Localization.balance_currency, balance, 0) { showPicker(false) }
		row(Localization.token_price_currency, values[2] ?: getString(Localization.currency_follow_balance), 1) { showPicker(true) }
		row(Localization.token_price_precision, values[3] ?: getString(Localization.currency_precision_auto), 2) {
			val choices = arrayOf(getString(Localization.currency_precision_auto)) + (2..8).map(Int::toString)
			AlertDialog.Builder(requireContext()).setTitle(Localization.token_price_precision)
				.setSingleChoiceItems(choices, precision?.minus(1) ?: 0) { dialog, which ->
					viewModel.selectPrecision(if (which == 0) null else which + 1)
					dialog.dismiss()
				}.show()
		}
		val preview = TextView(requireContext())
		val balanceExample = CurrencyFormatter.format(balance, BigDecimal("1234.56"))
		val priceExample = CurrencyFormatter.formatTokenPrice(price, BigDecimal("2.34567891"), precision)
		preview.text = getString(Localization.currency_preview, balanceExample, priceExample)
		preview.setPadding(0, 24, 0, 0)
		overview.addView(preview)
	}

	companion object {
		fun newInstance() = CurrencyScreen()
	}
}
