package com.peter.garmin.camera

import org.junit.Assert.*
import org.junit.Test

class CapturePolicyTest {
    @Test fun commandIdsCanRestartWithoutReplayingOldShots() {
        val history = CommandHistory()
        assertTrue(history.accept(17, 1))
        assertFalse(history.accept(17, 1))
        assertTrue(history.accept(18, 1))
        assertFalse(history.accept(17, 1))
        assertFalse(history.accept(18, 0))
    }

    @Test fun missingOwnerAndLockedScreenBlockCapture() {
        assertFalse(CapturePolicy.canTrigger(true, true, null, null))
        assertFalse(CapturePolicy.canTrigger(true, true, "camera", "mail"))
        assertFalse(CapturePolicy.canTrigger(true, false, "camera", "camera"))
        assertFalse(CapturePolicy.canTrigger(false, true, "camera", "camera"))
        assertTrue(CapturePolicy.canTrigger(true, true, "camera", "camera"))
    }

    @Test fun strongChangeIsImmediate() {
        assertTrue(ThumbnailChange(intArrayOf(0)).updated(intArrayOf(0x303030)))
    }

    @Test fun steadySmallChangeNeedsTwoSamples() {
        val detector = ThumbnailChange(intArrayOf(0))
        assertFalse(detector.updated(intArrayOf(0x040404)))
        assertFalse(detector.updated(intArrayOf(0)))
        assertFalse(detector.updated(intArrayOf(0x040404)))
        assertTrue(detector.updated(intArrayOf(0x050505)))
    }

    @Test fun noChangeDoesNotResendAnOldPhoto() {
        val detector = ThumbnailChange(intArrayOf(0x223344))
        repeat(15) { assertFalse(detector.updated(intArrayOf(0x223344))) }
    }

    @Test fun retryOnlyTransientHttpFailures() {
        for (code in listOf(408,429,500,503)) assertTrue(CapturePolicy.retryHttp(code))
        for (code in listOf(400,401,403,404,410,413)) assertFalse(CapturePolicy.retryHttp(code))
    }

    @Test fun sessionSurvivesParsing() {
        val msg = mapOf("v" to 1, "type" to "capture", "session" to 321, "id" to 5)
        assertEquals(321, RemoteProtocol.parseWatchMessage(listOf(msg))?.session)
    }
}
