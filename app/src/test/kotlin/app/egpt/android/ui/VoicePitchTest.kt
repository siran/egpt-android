package app.egpt.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class VoicePitchTest {
    @Test fun outOfRangeIsClamped() {
        assertEquals(0.5f, VoicePitch.clamp(0f), 0f)
        assertEquals(1.5f, VoicePitch.clamp(9f), 0f)
        assertEquals(0.8f, VoicePitch.clamp(0.8f), 0f)
        assertEquals(1f, VoicePitch.clamp(Float.NaN), 0f)
    }

    @Test fun percentAndBack() {
        assertEquals(100, VoicePitch.percent(VoicePitch.DEFAULT))
        assertEquals(50, VoicePitch.percent(-1f))
        assertEquals(150, VoicePitch.percent(2f))
        for (p in VoicePitch.MIN_PERCENT..VoicePitch.MAX_PERCENT) assertEquals(p, VoicePitch.percent(VoicePitch.ofPercent(p)))
    }
}
