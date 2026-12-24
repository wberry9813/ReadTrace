package com.dmer.neoreaderrecords

import org.junit.Assert.*
import org.junit.Test

class Poke6RefreshTest {
    @Test fun onlyConfirmedModelAndPlatformAreEligible() {
        assertTrue(Poke6Refresh.matches("Poke6", true, 30))
        assertFalse(Poke6Refresh.matches("Poke6", false, 30))
        assertFalse(Poke6Refresh.matches("Poke6", true, 31))
        for (model in listOf("Poke6S", "P6", "Poke7", "Leaf5", "Poke6 Pro", "")) {
            assertFalse(Poke6Refresh.matches(model, true, 30))
        }
    }
}
