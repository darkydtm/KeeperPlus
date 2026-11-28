package com.tonapps.tonkeeper.ui.screen.start

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import com.tonapps.tonkeeper.extensions.capitalized
import com.tonapps.tonkeeper.extensions.openLanguageSettings
import com.tonapps.tonkeeper.ui.base.BaseListWalletScreen
import com.tonapps.tonkeeper.ui.base.ScreenContext
import com.tonapps.tonkeeper.ui.screen.settings.currency.CurrencyScreen
import com.tonapps.tonkeeper.ui.screen.settings.main.list.Adapter
import com.tonapps.tonkeeper.ui.screen.settings.main.list.Item
import com.tonapps.tonkeeper.ui.screen.settings.preferences.HapticsScreen
import com.tonapps.tonkeeper.ui.screen.settings.preferences.PromotionsScreen
import com.tonapps.tonkeeper.ui.screen.settings.theme.ThemeScreen
import com.tonapps.tonkeeper.ui.screen.support.SupportScreen
import com.tonapps.uikit.list.ListCell
import com.tonapps.wallet.data.settings.SettingsRepository
import com.tonapps.wallet.localization.Language
import com.tonapps.wallet.localization.Localization
import org.koin.android.ext.android.inject
import uikit.base.BaseFragment

class StartSettingsScreen : BaseListWalletScreen<ScreenContext.None>(ScreenContext.None), BaseFragment.SwipeBack {

	override val fragmentName = "StartSettingsScreen"
	override val viewModel = null
	private val settings: SettingsRepository by inject()
	private val adapter = Adapter(::onClickItem)

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		setTitle(getString(Localization.settings))
		setAdapter(adapter)
	}

	override fun onResume() {
		super.onResume()
		val language = AppCompatDelegate.getApplicationLocales().get(0)
			?.let { Language(it.toLanguageTag()).nameLocalized }
			.orEmpty().ifEmpty { getString(Localization.system) }.capitalized
		adapter.submitList(listOf(
			Item.Currency(settings.currency.code, ListCell.Position.FIRST),
			Item.Language(language, ListCell.Position.MIDDLE),
			Item.Theme(ListCell.Position.LAST),
			Item.Space,
			Item.Promotions(ListCell.Position.FIRST),
			Item.ClickHaptics(ListCell.Position.LAST),
			Item.Space,
			Item.Support(ListCell.Position.SINGLE),
		))
	}

	private fun onClickItem(item: Item) {
		when (item) {
			is Item.Currency -> navigation?.add(CurrencyScreen.newInstance())
			is Item.Language -> requireContext().openLanguageSettings()
			is Item.Theme -> navigation?.add(ThemeScreen.newInstance())
			is Item.Promotions -> navigation?.add(PromotionsScreen())
			is Item.ClickHaptics -> navigation?.add(HapticsScreen())
			is Item.Support -> navigation?.add(SupportScreen.newInstance())
			else -> Unit
		}
	}
}
