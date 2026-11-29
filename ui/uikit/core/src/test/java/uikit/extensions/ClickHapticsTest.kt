package uikit.extensions

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClickHapticsTest {
    @Test
    fun disabledPreferenceBlocksFeedback() {
        assertFalse(ClickHaptics.clickHapticAllowed(false, true, true))
    }

    @Test
    fun viewOrSystemSettingBlocksFeedback() {
        assertFalse(ClickHaptics.clickHapticAllowed(true, false, true))
        assertFalse(ClickHaptics.clickHapticAllowed(true, true, false))
    }

    @Test
    fun enabledPreferenceAllowsFeedback() {
        assertTrue(ClickHaptics.clickHapticAllowed(true, true, true))
    }

	@Test
	fun strengthMapsToDistinctEffectsAndClamps() {
		assertEquals(40, ClickHaptics.clickHapticAmplitude(0))
		assertEquals(40, ClickHaptics.clickHapticAmplitude(1))
		assertEquals(130, ClickHaptics.clickHapticAmplitude(2))
		assertEquals(255, ClickHaptics.clickHapticAmplitude(3))
		assertEquals(255, ClickHaptics.clickHapticAmplitude(99))
	}

	@Test
	fun durationUsesDiscreteClampedValues() {
		assertEquals(20, ClickHaptics.DEFAULT_DURATION_MS)
		assertEquals(10, ClickHaptics.durationForLevel(-1))
		assertEquals(20, ClickHaptics.durationForLevel(1))
		assertEquals(30, ClickHaptics.durationForLevel(3))
		assertEquals(0, ClickHaptics.durationLevel(10))
		assertEquals(1, ClickHaptics.durationLevel(20))
		assertEquals(2, ClickHaptics.durationLevel(30))
		assertEquals(0, ClickHaptics.durationLevel(-1))
		assertEquals(2, ClickHaptics.durationLevel(99))
	}
}
