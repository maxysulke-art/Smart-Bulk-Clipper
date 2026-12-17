package com.maxysulke.smartbulkclipper

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchNotificationThrottleTest {
    @Test fun firstUpdateIsImmediate() {
        assertTrue(BatchNotificationThrottle.shouldPost(100L, 0L, -1, "", 0, "Starting"))
    }

    @Test fun unchangedStateDoesNotPostAgain() {
        assertFalse(BatchNotificationThrottle.shouldPost(900L, 100L, 25, "Rendering", 25, "Rendering"))
    }

    @Test fun meaningfulChangeWaitsForThrottleWindow() {
        assertFalse(BatchNotificationThrottle.shouldPost(450L, 100L, 25, "Rendering", 26, "Rendering"))
        assertTrue(BatchNotificationThrottle.shouldPost(600L, 100L, 25, "Rendering", 26, "Rendering"))
    }

    @Test fun stageChangeAlsoWaitsForThrottleWindow() {
        assertTrue(BatchNotificationThrottle.shouldPost(700L, 100L, 25, "Rendering", 25, "Exporting"))
    }
}
