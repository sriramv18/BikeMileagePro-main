package com.sriram.bikemileagepro

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RideLinkTest {
    @Test fun onlyTheTrackedDeviceAndTransportCanEndTheRide() {
        val bike = "00:11:22:33:44:AA"
        assertTrue(matchesRideLink(bike, RideLink.BLE, "00:11:22:33:44:aa", RideLink.BLE))
        assertTrue(matchesRideLink(bike, RideLink.BLE, bike, null))
        assertFalse(matchesRideLink(bike, RideLink.BLE, bike, RideLink.CLASSIC))
        assertFalse(matchesRideLink(bike, RideLink.BLE, "00:11:22:33:44:BB", RideLink.BLE))
        assertFalse(matchesRideLink(bike, RideLink.BLE, null, RideLink.BLE))
        assertFalse(matchesRideLink(null, null, bike, RideLink.BLE))
    }
}
