package com.tonapps.tonkeeper.ui.screen.staking.viewer

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp as composeDp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import com.tonapps.tonkeeper.koin.serverConfig
import com.tonapps.trading.screens.details.FavoriteActionIcon
import com.tonapps.uikit.icon.UIKitIcon
import ui.components.moon.MoonActionIcon
import ui.components.popup.ActionMenu
import ui.components.popup.ComposeActionItem
import ui.painterResource
import ui.theme.UIKit
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.tonapps.bus.core.contract.UtmParameters
import com.tonapps.extensions.uri
import com.tonapps.tonkeeper.Environment
import com.tonapps.tonkeeper.koin.walletViewModel
import com.tonapps.tonkeeper.ui.base.BaseListWalletScreen
import com.tonapps.tonkeeper.ui.base.ScreenContext
import com.tonapps.tonkeeper.ui.screen.browser.dapp.DAppScreenFactory
import com.tonapps.tonkeeper.ui.screen.staking.stake.StakingScreen
import com.tonapps.tonkeeper.ui.screen.staking.unstake.UnStakeScreen
import com.tonapps.tonkeeper.ui.screen.staking.viewer.list.Adapter
import com.tonapps.uikit.color.backgroundPageColor
import com.tonapps.wallet.api.entity.EthenaEntity
import com.tonapps.blockchain.model.legacy.WalletEntity
import com.tonapps.tonkeeper.extensions.failureToast
import com.tonapps.wallet.localization.Localization
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import org.koin.android.ext.android.inject
import org.koin.core.parameter.parametersOf
import ui.theme.Dimens
import ui.theme.MoonTheme
import uikit.base.BaseFragment
import uikit.extensions.applyNavBottomPadding
import uikit.extensions.collectFlow
import uikit.extensions.dp
import kotlin.math.roundToInt

class StakeViewerScreen(wallet: WalletEntity): BaseListWalletScreen<ScreenContext.Wallet>(ScreenContext.Wallet(wallet)), BaseFragment.SwipeBack {

    override val fragmentName: String = "StakeViewerScreen"

    override val viewModel: StakeViewerViewModel by walletViewModel { parametersOf(args.address, args.ethenaType, args.utm) }

    private val args: StakeViewerArgs by lazy { StakeViewerArgs(requireArguments()) }

    private val environment: Environment by inject()
    private val dappScreenFactory: DAppScreenFactory by inject()

    private val adapter = Adapter()

    private val actionsState = mutableStateOf<StakeViewerActions?>(null)
    private var actionsBarView: ComposeView? = null
    private var listBottomPadding = 0
    private var appliedBarVisible: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.uiStateFlow.catch {
            navigation?.failureToast(Localization.unknown_error)
            finish()
        }.onEach(::applyState).launchIn(lifecycleScope)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val title = when {
            args.ethenaType.isNotEmpty() -> getString(Localization.staked_usde)
            else -> args.name
        }
        setTitle(title)
		val headerActions = ComposeView(requireContext()).apply {
			setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
			setContent {
				MoonTheme(colorScheme = environment.theme) {
					val token by viewModel.tokenActions.collectAsState()
					var expanded by remember { mutableStateOf(false) }
					val items = buildList {
						if (args.address.isNotEmpty() || token != null) {
							add(ComposeActionItem(id = "details", text = stringResource(Localization.view_details), iconPainter = painterResource(UIKitIcon.ic_globe_16)))
						}
						if (token != null) {
							add(ComposeActionItem(id = "visibility", text = stringResource(if (token!!.hidden) Localization.show_in_portfolio else Localization.hide_from_portfolio), iconPainter = painterResource(if (token!!.hidden) UIKitIcon.ic_eye_outline_28 else UIKitIcon.ic_eye_disable_16)))
						}
					}
					Row {
						if (items.isNotEmpty()) {
							Box {
								MoonActionIcon(painter = painterResource(UIKitIcon.ic_ellipsis_16), onClick = { expanded = true }, tintColor = UIKit.colorScheme.buttonSecondary.primaryForeground, backgroundColor = UIKit.colorScheme.buttonSecondary.primaryBackground)
								ActionMenu(expanded = expanded, onDismissRequest = { expanded = false }, items = items, onItemClick = { item, _ ->
									expanded = false
									if (item.id == "visibility") viewModel.toggleTokenVisibility() else {
										val address = token?.address ?: args.address
										val url = requireContext().serverConfig?.accountExplorer?.format(address)
										if (url != null) navigation?.openURL(url)
									}
								})
							}
						}
						if (token != null) {
							Spacer(Modifier.width(8.composeDp))
							FavoriteActionIcon(isFavorite = token!!.favorite, onClick = viewModel::toggleFavorite)
						}
					}
				}
			}
		}
		headerView.actionView.visibility = View.GONE
		headerView.setRightContent(headerActions)
        setAdapter(adapter)
        collectFlow(viewModel.poolNameFlow, ::setTitle)

        listBottomPadding = listView.paddingBottom
        // The bar sits on the legacy page, whose theme can differ from environment.theme.
        val pageColor = Color(requireContext().backgroundPageColor)
        val actionsBar = ComposeView(requireContext()).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            )
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val actions = actionsState.value
                if (actions != null) {
                    MoonTheme(colorScheme = environment.theme) {
                        StakeViewerActionsBar(
                            unstakeEnabled = !actions.unstakeDisabled,
                            stakeEnabled = !actions.stakeDisabled,
                            onUnstakeClick = { openUnstake(actions) },
                            onStakeClick = { openStake(actions) },
                            backgroundColor = pageColor,
                        )
                    }
                }
            }
        }
        view.findViewById<FrameLayout>(uikit.R.id.list_container).addView(actionsBar)
        actionsBarView = actionsBar
        applyActionsBarVisibility()
    }

    override fun onDestroyView() {
        actionsBarView = null
        appliedBarVisible = null
        super.onDestroyView()
    }

    private fun applyState(state: StakeViewerUiState) {
        adapter.submitList(state.items)
        actionsState.value = state.actions
        applyActionsBarVisibility()
    }

    private fun applyActionsBarVisibility() {
        val actionsBar = actionsBarView ?: return
        val visible = actionsState.value != null
        if (visible == appliedBarVisible) {
            return
        }
        appliedBarVisible = visible
        actionsBar.isVisible = visible
        val barHeight = if (visible) {
            Dimens.heightActionBar.value.roundToInt().dp
        } else {
            0
        }
        listView.applyNavBottomPadding(listBottomPadding + barHeight)
        ViewCompat.requestApplyInsets(listView)
    }

    private fun openStake(actions: StakeViewerActions) {
        when {
            actions.poolAddress != null -> navigation?.add(
                StakingScreen.newInstance(
                    actions.wallet,
                    from = "staking_viewer",
                    poolAddress = actions.poolAddress,
                    utm = actions.utm,
                )
            )
            actions.ethenaMethod != null -> openEthenaDApp(actions, actions.ethenaMethod.depositUrl)
        }
    }

    private fun openUnstake(actions: StakeViewerActions) {
        when {
            actions.poolAddress != null -> navigation?.add(
                UnStakeScreen.newInstance(actions.wallet, actions.poolAddress, actions.utm)
            )
            actions.ethenaMethod != null -> openEthenaDApp(actions, actions.ethenaMethod.withdrawalUrl)
        }
    }

    private fun openEthenaDApp(actions: StakeViewerActions, url: String) {
        val method = actions.ethenaMethod ?: return
        navigation?.add(
            dappScreenFactory.create(
                wallet = actions.wallet,
                title = method.name,
                url = url.toUri(),
                iconUrl = actions.iconRes?.uri().toString(),
                source = "staking_viewer",
                forceConnect = true,
            )
        )
    }

    companion object {

        fun newInstance(
            wallet: WalletEntity,
            address: String,
            name: String,
            utm: UtmParameters = UtmParameters.Empty,
        ): StakeViewerScreen {
            val fragment = StakeViewerScreen(wallet)
            fragment.setArgs(StakeViewerArgs(address, name, "", utm))
            return fragment
        }

        fun newInstance(wallet: WalletEntity, ethenaType: EthenaEntity.Method.Type): StakeViewerScreen {
            val fragment = StakeViewerScreen(wallet)
            fragment.setArgs(StakeViewerArgs(ethenaType = ethenaType.id, address = "", name = ""))
            return fragment
        }
    }
}