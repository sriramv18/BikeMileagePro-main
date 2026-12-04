package com.sriram.bikemileagepro

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BikePhotoMatchTest {
    @Test fun matchesAlternateModelFormattingAndPrefixes() {
        assertTrue(bikeModelMatches("Yamaha R15", "Yamaha YZF-R15"))
        assertTrue(bikeModelMatches("KTM Duke 390", "KTM 390 Duke"))
        assertTrue(bikeModelMatches("Royal Enfield Himalayan 450", "File:Royal Enfield Himalayan 450 side view.jpg"))
        assertTrue(bikeModelMatches("Honda H'ness CB350", "Honda H’ness CB 350"))
    }

    @Test fun rejectsDifferentMakesAndModelNumbers() {
        assertFalse(bikeModelMatches("Yamaha R15", "Yamaha YZF-R125"))
        assertFalse(bikeModelMatches("Royal Enfield Himalayan 450", "Royal Enfield Himalayan 411"))
        assertFalse(bikeModelMatches("Yamaha MT-15", "Honda CB150R"))
    }
}
