package com.tonapps.tonkeeper.ui.screen.settings.currency

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.tonapps.icu.CurrencyFormatter
import com.tonapps.tonkeeper.ui.base.BaseWalletScreen
import com.tonapps.tonkeeper.ui.base.ScreenContext
import com.tonapps.tonkeeper.ui.screen.settings.currency.list.Adapter
import com.tonapps.tonkeeper.ui.screen.settings.currency.list.Item
import com.tonapps.tonkeeper.worker.WidgetUpdaterWorker
import com.tonapps.tonkeeperx.R
import com.tonapps.uikit.color.buttonPrimaryBackgroundColor
import com.tonapps.uikit.color.textPrimaryColor
import com.tonapps.uikit.color.textTertiaryColor
import com.tonapps.uikit.icon.UIKitIcon
import com.tonapps.uikit.list.ListCell
import com.tonapps.wallet.api.entity.CurrencyEntity
import com.tonapps.wallet.localization.Localization
import java.math.BigDecimal
import kotlinx.coroutines.flow.combine
import org.koin.androidx.viewmodel.ext.android.viewModel
import uikit.base.BaseFragment
import uikit.extensions.applyNavBottomPadding
import uikit.extensions.collectFlow
import uikit.extensions.dp
import uikit.extensions.drawable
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
	private var picking = false
	private lateinit var overview: View
	private lateinit var picker: View
	private lateinit var header: HeaderView
	private lateinit var search: SearchInput

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		header = view.findViewById(R.id.header)
		header.setIcon(UIKitIcon.ic_chevron_left_16)
		header.doOnCloseClick = { if (picking) showOverview() else finish() }
		overview = view.findViewById(R.id.overview_scroll)
		picker = view.findViewById(R.id.picker)
		showOverview()
		val options = view.findViewById<LinearLayout>(R.id.overview)
		options.applyNavBottomPadding(options.paddingBottom)
		setupOverview(options)

		search = view.findViewById(R.id.search)
		search.text = viewModel.searchQuery.value
		search.doOnTextChanged = { viewModel.searchQuery.value = it?.toString()?.trim().orEmpty() }

		listView = view.findViewById(R.id.list)
		listView.adapter = adapter
		listView.applyNavBottomPadding(listView.paddingBottom)
		viewLifecycleOwner.collectFlow(listView.topScrolled, header::setDivider)
		val empty = view.findViewById<View>(R.id.empty)
		viewLifecycleOwner.collectFlow(viewModel.uiItemsFlow) { items ->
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
		header.title = getString(if (price) Localization.token_price_currency else Localization.primary_currency)
	}

	private fun setupOverview(layout: LinearLayout) {
		val context = layout.context
		val primary = ItemIconView(context).apply {
			text = getString(Localization.primary_currency)
			position = ListCell.Position.FIRST
			setOnClickListener { showPicker(false) }
		}
		val separate = ItemSwitchView(context).apply {
			text = getString(Localization.token_price_use_separate_currency)
			setChecked(viewModel.separateCurrencyFlow.value, false)
			doOnCheckedChanged = { checked, byUser ->
				if (byUser) viewModel.useSeparateCurrency(checked)
			}
		}
		val price = ItemIconView(context).apply {
			text = getString(Localization.token_price_currency)
			isVisible = viewModel.separateCurrencyFlow.value
			position = ListCell.Position.LAST
			setOnClickListener { showPicker(true) }
		}
		layout.addView(primary)
		layout.addView(separate)
		layout.addView(price)

		val card = LinearLayout(context).apply {
			orientation = LinearLayout.VERTICAL
			background = ListCell.Position.SINGLE.drawable(context)
			setPadding(16.dp, 16.dp, 16.dp, 16.dp)
		}
		val title = getString(Localization.token_price_precision)
		val label = TextView(context).apply {
			setTextAppearance(uikit.R.style.TextAppearance_Label1)
			setTextColor(context.textPrimaryColor)
		}
		val slider = SeekBar(context).apply {
			max = 7
			contentDescription = title
			val tint = ColorStateList.valueOf(context.buttonPrimaryBackgroundColor)
			progressTintList = tint
			thumbTintList = tint
			setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
				override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
					if (fromUser) viewModel.selectPrecision((progress + 1).takeIf { progress > 0 })
				}
				override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
				override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
			})
		}
		val preview = TextView(context).apply {
			setTextAppearance(uikit.R.style.TextAppearance_Body2)
			setTextColor(context.textTertiaryColor)
		}
		card.addView(label)
		card.addView(slider)
		card.addView(preview)
		layout.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
			topMargin = 16.dp
		})

		viewLifecycleOwner.collectFlow(viewModel.separateCurrencyFlow) { enabled ->
			separate.setChecked(enabled, false)
			separate.position = if (enabled) ListCell.Position.MIDDLE else ListCell.Position.LAST
			price.isVisible = enabled
		}
		viewLifecycleOwner.collectFlow(combine(viewModel.currencyFlow, viewModel.priceCurrencyFlow, viewModel.precisionFlow, ::Triple)) { (primaryCurrency, priceCurrency, precision) ->
			primary.description = primaryCurrency.code
			price.description = priceCurrency.code
			slider.progress = precision?.minus(1) ?: 0
			val level = precision?.toString() ?: getString(Localization.currency_precision_auto)
			label.text = "$title: $level"
			ViewCompat.setStateDescription(slider, level)
			val balanceExample = CurrencyFormatter.format(primaryCurrency.code, BigDecimal("1234.56"))
			val priceExample = CurrencyFormatter.formatTokenPrice(priceCurrency.code, BigDecimal("2.34567891"), precision)
			preview.text = getString(Localization.currency_preview, balanceExample, priceExample)
		}
	}

	companion object {
		fun newInstance() = CurrencyScreen()
	}
}
