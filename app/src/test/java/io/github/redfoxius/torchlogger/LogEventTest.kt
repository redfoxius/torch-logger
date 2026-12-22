package io.github.redfoxius.torchlogger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogEventTest {
    @Test
    fun serializeAndParseRoundTrip() {
        val event = LogEvent(1_700_000_000_123, EventType.TORCH_OFF, "0", "світив\t1.2 с", "заряд 50%\n", 1_200)
        val parsed = LogEvent.parse(event.serialize())!!
        assertEquals(event.time, parsed.time)
        assertEquals(EventType.TORCH_OFF, parsed.type)
        assertEquals("0", parsed.cameraId)
        assertEquals("світив 1.2 с", parsed.details)
        assertEquals("заряд 50% ", parsed.device)
        assertEquals(1_200L, parsed.durationMs)
        assertTrue(parsed.isShortOn)
    }

    @Test
    fun parseWithoutCameraOrDuration() {
        val parsed = LogEvent.parse(LogEvent(5, EventType.MARK_NO_LIGHT, null, "", "").serialize())!!
        assertNull(parsed.cameraId)
        assertNull(parsed.durationMs)
        assertFalse(parsed.isShortOn)
    }

    @Test
    fun badLinesAreSkipped() {
        assertNull(LogEvent.parse(""))
        assertNull(LogEvent.parse("x\tTORCH_ON\t0\t\t\t-"))
        assertNull(LogEvent.parse("1\tNOPE\t0\t\t\t-"))
    }

    @Test
    fun trackerMeasuresHowLongTheTorchWasOn() {
        val t = TorchTracker()
        val first = t.update("0", false, 1_000)
        assertTrue(first.initial)
        assertNull(first.durationMs)
        assertFalse(t.update("0", true, 2_000).initial)
        assertEquals(800L, t.update("0", false, 2_800).durationMs)
        assertEquals(false, t.state("0"))
    }

    @Test
    fun unavailableForgetsTheStart() {
        val t = TorchTracker()
        t.update("0", true, 1_000)
        t.unavailable("0")
        assertNull(t.update("0", false, 5_000).durationMs)
    }
}
