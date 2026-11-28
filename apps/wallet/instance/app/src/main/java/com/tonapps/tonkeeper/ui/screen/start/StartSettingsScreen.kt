package com.tonapps.tonkeeper.ui.screen.start

import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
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
import com.tonapps.wallet.localization.SupportedLanguages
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
		updateItems()
	}

	private fun updateItems() {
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
			is Item.Language -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
				requireContext().openLanguageSettings()
			} else {
				showLanguageDialog()
			}
			is Item.Theme -> navigation?.add(ThemeScreen.newInstance())
			is Item.Promotions -> navigation?.add(PromotionsScreen())
			is Item.ClickHaptics -> navigation?.add(HapticsScreen())
			is Item.Support -> navigation?.add(SupportScreen.newInstance())
			else -> Unit
		}
	}

	private fun showLanguageDialog() {
		val languages = SupportedLanguages.map { language ->
			if (language.code == Language.DEFAULT) {
				getString(Localization.system)
			} else {
				language.nameLocalized.capitalized
			}
		}.toTypedArray()
		val selected = AppCompatDelegate.getApplicationLocales().get(0)
		val checked = if (selected == null) 0 else SupportedLanguages.indexOfFirst {
			it.code != Language.DEFAULT && LocaleListCompat.forLanguageTags(it.code).get(0) == selected
		}
		AlertDialog.Builder(requireContext())
			.setTitle(Localization.language)
			.setSingleChoiceItems(languages, checked) { dialog, which ->
				val language = SupportedLanguages[which]
				AppCompatDelegate.setApplicationLocales(
					if (language.code == Language.DEFAULT) {
						LocaleListCompat.getEmptyLocaleList()
					} else {
						LocaleListCompat.forLanguageTags(language.code)
					}
				)
				dialog.dismiss()
				if (isAdded) updateItems()
			}
			.show()
	}
}
