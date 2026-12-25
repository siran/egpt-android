package app.egpt.android.ui

import kotlin.math.roundToInt

/** The pitch of what is read aloud: 1.0 is the voice as it is. One value for all voices. */
object VoicePitch {
    const val MIN_PERCENT = 50
    const val MAX_PERCENT = 150
    const val MIN = MIN_PERCENT / 100f
    const val MAX = MAX_PERCENT / 100f
    const val DEFAULT = 1f

    fun clamp(pitch: Float): Float = if (pitch.isNaN()) DEFAULT else pitch.coerceIn(MIN, MAX)

    fun percent(pitch: Float): Int = (clamp(pitch) * 100).roundToInt()

    fun ofPercent(percent: Int): Float = clamp(percent / 100f)
}
