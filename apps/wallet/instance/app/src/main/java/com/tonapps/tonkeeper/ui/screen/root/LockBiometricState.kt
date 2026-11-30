package com.tonapps.tonkeeper.ui.screen.root

import com.tonapps.wallet.data.passcode.LockScreen

internal fun isLockWaiting(state: LockScreen.State): Boolean =
	state == LockScreen.State.Input || state == LockScreen.State.Biometric || state is LockScreen.State.Error
