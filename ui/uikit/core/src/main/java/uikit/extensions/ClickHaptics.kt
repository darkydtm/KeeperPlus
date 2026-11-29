package uikit.extensions

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View

/** Optional feedback for ordinary clicks; semantic confirmation/rejection feedback is separate. */
object ClickHaptics {
    private const val PREFS = "click_haptics"
    private const val ENABLED = "enabled"
    private const val STRENGTH = "strength"
	private const val DURATION = "duration"
	const val DEFAULT_DURATION_MS = 20

	fun durationForLevel(level: Int): Int = (level.coerceIn(0, 2) + 1) * 10

	fun durationLevel(duration: Int): Int = ((duration.coerceIn(10, 30) + 5) / 10 - 1).coerceIn(0, 2)

	fun getDuration(context: Context): Int = durationForLevel(durationLevel(
		context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(DURATION, DEFAULT_DURATION_MS),
	))

	fun setDuration(context: Context, duration: Int) {
		context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
			.putInt(DURATION, durationForLevel(durationLevel(duration))).apply()
	}

    fun getEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, enabled).apply()
    }

    fun getStrength(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(STRENGTH, 2).coerceIn(1, 3)

    fun setStrength(context: Context, strength: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(STRENGTH, strength.coerceIn(1, 3)).apply()
    }

    internal fun clickHapticAllowed(enabled: Boolean, viewEnabled: Boolean, systemEnabled: Boolean): Boolean =
        enabled && viewEnabled && systemEnabled

	internal fun clickHapticAmplitude(strength: Int): Int = when (strength.coerceIn(1, 3)) {
		1 -> 40
		3 -> 255
		else -> 130
	}

    fun perform(view: View) {
        val context = view.context
        if (!clickHapticAllowed(
                getEnabled(context),
                view.isHapticFeedbackEnabled,
                Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 0) != 0,
            )
        ) return

        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && vibrator != null && vibrator.hasVibrator()) {
			val amplitude = if (vibrator.hasAmplitudeControl()) {
				clickHapticAmplitude(getStrength(context))
			} else {
				VibrationEffect.DEFAULT_AMPLITUDE
			}
			val effect = VibrationEffect.createOneShot(getDuration(context).toLong(), amplitude)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(effect, VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_TOUCH).build())
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
            }
        } else {
            // The platform respects system haptic settings and device-specific feedback.
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
}
