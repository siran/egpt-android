package app.egpt.android.phone

import app.egpt.android.phone.PhoneControls.Parsed
import app.egpt.android.phone.PhoneControls.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlsTest {
    private fun ok(vararg kv: Pair<String, Any?>) = PhoneControls.parse(mapOf(*kv)) as Parsed.Ok
    private fun err(vararg kv: Pair<String, Any?>) = (PhoneControls.parse(mapOf(*kv)) as Parsed.Err).message

    @Test fun percentVolumeParses() {
        val r = ok("setting" to "media_volume", "value" to 40)
        assertEquals(Target.Pct(40), r.target)
        assertEquals(Target.Pct(40), ok("setting" to "media_volume", "value" to 40.0).target)
        assertEquals(Target.Pct(0), ok("setting" to "alarm_volume", "value" to 0L).target)
    }

    @Test fun unknownSettingIsRefusedAndListsTheKnownOnes() {
        val m = err("setting" to "wifi_password", "value" to 1)
        assertTrue(m.contains("unknown setting"))
        assertTrue(m.contains("media_volume") && m.contains("torch"))
        assertTrue(err("value" to 1).contains("setting: required"))
    }

    @Test fun outOfRangeAndWrongTypesAreRefused() {
        assertTrue(err("setting" to "media_volume", "value" to 101).contains("out of range"))
        assertTrue(err("setting" to "media_volume", "value" to -1).contains("out of range"))
        assertTrue(err("setting" to "media_volume", "value" to 10.5).contains("whole number"))
        assertTrue(err("setting" to "media_volume", "value" to "loud").contains("whole number"))
        assertTrue(err("setting" to "brightness", "value" to 0).contains("out of range"))
        assertTrue(err("setting" to "screen_timeout", "value" to 5).contains("out of range"))
        assertTrue(err("setting" to "screen_timeout", "value" to 100000).contains("out of range"))
    }

    @Test fun choicesAndSwitches() {
        assertEquals(Target.Choice("vibrate"), ok("setting" to "ringer_mode", "value" to " Vibrate ").target)
        assertTrue(err("setting" to "ringer_mode", "value" to "loud").contains("normal|vibrate|silent"))
        assertEquals(Target.Choice("alarms"), ok("setting" to "do_not_disturb", "value" to "alarms").target)
        assertEquals(Target.Flag(true), ok("setting" to "torch", "value" to "on").target)
        assertEquals(Target.Flag(false), ok("setting" to "auto_rotate", "value" to false).target)
        assertTrue(err("setting" to "torch", "value" to "maybe").contains("on or off"))
        assertEquals(Target.Secs(30), ok("setting" to "screen_timeout", "value" to 30).target)
    }

    @Test fun forSecondsOnlyForTheSwitchesThatCutTheLinkAndOnlyWithOff() {
        assertEquals(60, ok("setting" to "wifi", "value" to false, "for_seconds" to 60).forSeconds)
        assertNull(ok("setting" to "wifi", "value" to false).forSeconds)
        assertTrue(err("setting" to "wifi", "value" to true, "for_seconds" to 60).contains("value off"))
        assertTrue(err("setting" to "torch", "value" to false, "for_seconds" to 60).contains("applies only to"))
        assertTrue(err("setting" to "airplane", "value" to false, "for_seconds" to 2).contains("from 5 to 3600"))
        assertTrue(err("setting" to "mobile_data", "value" to false, "for_seconds" to 4000).contains("from 5 to 3600"))
    }

    @Test fun screenSettingsAreMarkedForTheService() {
        for (id in listOf("wifi", "bluetooth", "location", "mobile_data", "airplane", "camera_location_tags")) {
            assertEquals(PhoneControls.Need.FULL_CONTROL, PhoneControls.spec(id)?.need)
        }
        assertEquals(PhoneControls.Need.WRITE_SETTINGS, PhoneControls.spec("brightness")?.need)
        assertEquals(PhoneControls.Need.DND_ACCESS, PhoneControls.spec("do_not_disturb")?.need)
        assertNull(PhoneControls.spec("media_volume")?.need)
    }

    @Test fun theAppsOwnSettingsNeverIncludeWhatAChatMayDo() {
        assertEquals(listOf("call_speech", "call_language", "call_interrupt_by_speaking", "call_models", "voice_pitch"), PhoneControls.APP_SPECS.map { it.id })
        assertEquals(PhoneControls.ALL.size, PhoneControls.ALL.map { it.id }.toSet().size)
        assertTrue(PhoneControls.parse(mapOf("setting" to "call_speech", "value" to "phone")) is PhoneControls.Parsed.Ok)
        assertTrue(PhoneControls.parse(mapOf("setting" to "call_speech", "value" to "cloud")) is PhoneControls.Parsed.Err)
        assertTrue(PhoneControls.parse(mapOf("setting" to "control", "value" to "on")) is PhoneControls.Parsed.Err)
    }

    @Test fun voicePitchIsAPercentFrom50To150() {
        assertEquals(Target.Pct(80), ok("setting" to "voice_pitch", "value" to 80).target)
        assertTrue(err("setting" to "voice_pitch", "value" to 49).contains("out of range"))
        assertTrue(err("setting" to "voice_pitch", "value" to 151).contains("out of range"))
    }

    @Test fun everyScreenSettingHasARecipe() {
        PhoneControls.SCREEN_SPECS.forEach { assertTrue(it.id, ScreenLogic.recipe(it.id) != null) }
    }

    @Test fun percentToStepsNeverRoundsALoudRequestToSilence() {
        assertEquals(15, PhoneControls.stepsFor(100, 0, 15))
        assertEquals(0, PhoneControls.stepsFor(0, 0, 15))
        assertEquals(1, PhoneControls.stepsFor(1, 0, 15))
        assertEquals(8, PhoneControls.stepsFor(50, 0, 15))
        assertEquals(1, PhoneControls.stepsFor(0, 1, 7))
        assertEquals(75, PhoneControls.stepsFor(50, 0, 150))
    }

    @Test fun stepsToPercentAndBack() {
        assertEquals(0, PhoneControls.percentOf(0, 0, 15))
        assertEquals(100, PhoneControls.percentOf(15, 0, 15))
        assertEquals(53, PhoneControls.percentOf(8, 0, 15))
        assertEquals(0, PhoneControls.percentOf(1, 1, 7))
        assertEquals(100, PhoneControls.percentOf(7, 1, 7))
        assertEquals(0, PhoneControls.percentOf(3, 3, 3))
        for (max in listOf(7, 15, 25)) for (s in 0..max) {
            assertEquals("steps $s of $max", s, PhoneControls.stepsFor(PhoneControls.percentOf(s, 0, max), 0, max))
        }
    }

    @Test fun brightnessUsesTheSystemRangeAndNeverZero() {
        assertEquals(255, PhoneControls.brightnessValue(100))
        assertEquals(1, PhoneControls.brightnessValue(0))
        assertEquals(3, PhoneControls.brightnessValue(1))
        assertEquals(128, PhoneControls.brightnessValue(50))
        assertEquals(50, PhoneControls.brightnessPercent(128))
        assertEquals(100, PhoneControls.brightnessPercent(255))
    }

    @Test fun ringSeconds() {
        assertEquals(30, PhoneControls.ringSeconds(emptyMap()).first)
        assertEquals(120, PhoneControls.ringSeconds(mapOf("seconds" to 120)).first)
        assertEquals(5, PhoneControls.ringSeconds(mapOf("seconds" to 5.0)).first)
        assertNull(PhoneControls.ringSeconds(mapOf("seconds" to 121)).first)
        assertNull(PhoneControls.ringSeconds(mapOf("seconds" to 0)).first)
        assertTrue(PhoneControls.ringSeconds(mapOf("seconds" to "ten")).second!!.contains("1 to 120"))
    }

    @Test fun doNotDisturbAndRingerMappings() {
        for (c in listOf("off", "priority", "alarms", "total")) assertEquals(c, PhoneControls.choiceOfFilter(PhoneControls.filterOf(c)))
        for (c in listOf("normal", "vibrate", "silent")) assertEquals(c, PhoneControls.choiceOfRinger(PhoneControls.ringerOf(c)))
        assertEquals(1, PhoneControls.filterOf("off"))
        assertEquals(3, PhoneControls.filterOf("total"))
        assertNull(PhoneControls.choiceOfFilter(0))
        assertEquals(0, PhoneControls.ringerOf("silent"))
    }

    @Test fun alarmArguments() {
        val (a, e) = PhoneAlarm.parse(mapOf("hour" to 7, "minute" to 30, "label" to "Wake up"))
        assertNull(e)
        assertEquals(PhoneAlarm.Alarm(7, 30, "Wake up"), a)
        assertTrue(PhoneAlarm.parse(mapOf("hour" to 24, "minute" to 0)).second!!.contains("hour"))
        assertTrue(PhoneAlarm.parse(mapOf("hour" to 1, "minute" to 60)).second!!.contains("minute"))
        assertTrue(PhoneAlarm.parse(mapOf("hour" to 1, "minute" to 1, "label" to "x".repeat(81))).second!!.contains("label"))
        assertEquals("", PhoneAlarm.parse(mapOf("hour" to 1, "minute" to 1)).first!!.label)
    }

    @Test fun describeTellsTypeAndRange() {
        val d = PhoneControls.describe(PhoneControls.spec("brightness")!!)
        assertEquals("percent", d["type"]); assertEquals(1, d["min"]); assertEquals(100, d["max"])
        assertEquals(listOf("normal", "vibrate", "silent"), PhoneControls.describe(PhoneControls.spec("ringer_mode")!!)["allowed"])
        assertTrue(PhoneControls.describe(PhoneControls.spec("wifi")!!).containsKey("for_seconds"))
    }
}
