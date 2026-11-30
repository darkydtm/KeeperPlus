package com.tonapps.tonkeeper.ui.screen.root

import com.tonapps.wallet.data.passcode.LockScreen
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockBiometricStateTest {
	@Test
	fun `allows biometrics while waiting for passcode`() {
		assertTrue(isLockWaiting(LockScreen.State.Input))
		assertTrue(isLockWaiting(LockScreen.State.Biometric))
		assertTrue(isLockWaiting(LockScreen.State.Error()))
	}

	@Test
	fun `disallows biometrics after passcode accepted`() {
		assertFalse(isLockWaiting(LockScreen.State.None))
		assertFalse(isLockWaiting(LockScreen.State.Migrating))
		assertFalse(isLockWaiting(LockScreen.State.NewChains))
	}
}
