package com.tonapps.tonkeeper.ui.screen.settings.currency

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.tonapps.tonkeeper.ui.base.BaseWalletScreen
import com.tonapps.tonkeeper.ui.base.ScreenContext
import com.tonapps.tonkeeper.ui.screen.settings.currency.list.Adapter
import com.tonapps.tonkeeper.ui.screen.settings.currency.list.Item
import com.tonapps.tonkeeper.worker.WidgetUpdaterWorker
import com.tonapps.tonkeeperx.R
import com.tonapps.uikit.icon.UIKitIcon
import com.tonapps.uikit.list.ListCell
import com.tonapps.wallet.api.entity.CurrencyEntity
import com.tonapps.wallet.localization.Localization
import kotlinx.coroutines.flow.combine
import org.koin.androidx.viewmodel.ext.android.viewModel
import uikit.base.BaseFragment
import uikit.extensions.applyNavBottomPadding
import uikit.extensions.collectFlow
import uikit.extensions.smartScrollTo
import uikit.extensions.topScrolled
import uikit.widget.HeaderView
import uikit.widget.SearchInput
import uikit.widget.SimpleRecyclerView
import uikit.widget.item.ItemIconView
import uikit.widget.item.ItemSwitchView

class CurrencyScreen: BaseWalletScreen<ScreenContext.None>(R.layout.fragment_currency, ScreenContext.None), BaseFragment.SwipeBack {

	override val fragmentName: String = "CurrencyScreen"
	override val viewModel: CurrencyViewModel by viewModel()

	private val adapter = Adapter(::selectCurrency)
	private lateinit var listView: SimpleRecyclerView
	private var initialScrollDone = false
	private var precisionLabel: TextView? = null
	private var precisionSlider: SeekBar? = null

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		val pickerMode = arguments?.containsKey(PICKER_PRICE) == true
		val price = arguments?.getBoolean(PICKER_PRICE) == true
		val header = view.findViewById<HeaderView>(R.id.header)
		header.title = getString(if (!pickerMode) Localization.currency_and_precision else if (price) Localization.token_price_currency else Localization.balance_currency)
		header.setIcon(UIKitIcon.ic_chevron_left_16)
		header.doOnCloseClick = { finish() }
		val overview = view.findViewById<LinearLayout>(R.id.overview)
		val picker = view.findViewById<View>(R.id.picker)
		overview.visibility = if (pickerMode) View.GONE else View.VISIBLE
		picker.visibility = if (pickerMode) View.VISIBLE else View.GONE

		if (pickerMode) {
			viewModel.pricePicker.value = price
			val search = view.findViewById<SearchInput>(R.id.search)
			search.text = viewModel.searchQuery.value
			search.doOnTextChanged = { viewModel.searchQuery.value = it?.toString()?.trim().orEmpty() }
			listView = view.findViewById(R.id.list)
			listView.adapter = adapter
			listView.applyNavBottomPadding(listView.paddingBottom)
			collectFlow(listView.topScrolled, header::setDivider)
			val empty = view.findViewById<View>(R.id.empty)
			collectFlow(viewModel.uiItemsFlow) { items ->
				empty.visibility = if (items.isEmpty() && viewModel.searchQuery.value.isNotEmpty()) View.VISIBLE else View.GONE
				setUiItems(items)
			}
		} else {
			collectFlow(combine(viewModel.currencyFlow, viewModel.priceCurrencyFlow, viewModel.sameCurrencyFlow) { balance, selected, linked ->
				Triple(balance.code, selected.code, linked)
			}) { (balance, selected, linked) -> renderOverview(overview, balance, selected, linked) }
			collectFlow(viewModel.precisionFlow) { precision -> updatePrecision(precision) }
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
		finish()
	}

	private fun renderOverview(overview: LinearLayout, balance: String, price: String, linked: Boolean) {
		overview.removeAllViews()
		val count = if (linked) 2 else 3
		fun row(title: Int, description: String, index: Int, pricePicker: Boolean) {
			val item = ItemIconView(requireContext())
			item.text = getString(title)
			item.description = description
			item.position = ListCell.getPosition(count, index)
			item.setOnClickListener { navigation?.add(newPicker(pricePicker)) }
			overview.addView(item)
		}
		row(Localization.balance_currency, balance, 0, false)
		val sameCurrency = ItemSwitchView(requireContext())
		sameCurrency.text = getString(Localization.currency_follow_balance)
		sameCurrency.position = ListCell.getPosition(count, 1)
		sameCurrency.setChecked(linked, false)
		sameCurrency.doOnCheckedChanged = { checked, byUser ->
			if (byUser) viewModel.setSameCurrency(checked)
		}
		overview.addView(sameCurrency)
		if (!linked) row(Localization.token_price_currency, price, 2, true)

		val label = TextView(requireContext())
		val slider = SeekBar(requireContext())
		slider.max = 7
		slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
			override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
				if (fromUser) viewModel.selectPrecision(progress + 1)
			}
			override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
			override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
		})
		overview.addView(label)
		overview.addView(slider)
		precisionLabel = label
		precisionSlider = slider
		updatePrecision(viewModel.precisionFlow.value)
	}

	private fun updatePrecision(precision: Int) {
		precisionLabel?.text = "${getString(Localization.token_price_precision)}: $precision"
		precisionSlider?.progress = precision - 1
	}

	override fun onDestroyView() {
		precisionLabel = null
		precisionSlider = null
		super.onDestroyView()
	}

	companion object {
		private const val PICKER_PRICE = "picker_price"
		fun newInstance() = CurrencyScreen()
		private fun newPicker(price: Boolean) = CurrencyScreen().apply {
			requireArguments().putBoolean(PICKER_PRICE, price)
		}
	}
}
