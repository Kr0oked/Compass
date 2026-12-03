/*
 * This file is part of Compass.
 * Copyright (C) 2026 Philipp Bobek <philipp.bobek@mailbox.org>
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Compass is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.bobek.compass.util

import com.bobek.compass.util.LocationProviderSelector.FUSED_PROVIDER
import com.bobek.compass.util.LocationProviderSelector.GPS_PROVIDER
import com.bobek.compass.util.LocationProviderSelector.NETWORK_PROVIDER
import org.junit.Assert.assertEquals
import org.junit.Test

private const val PASSIVE_PROVIDER = "passive"
private const val SDK_R = 30
private const val SDK_S = 31
private const val SDK_37 = 37

private val ALL = listOf(PASSIVE_PROVIDER, FUSED_PROVIDER, GPS_PROVIDER, NETWORK_PROVIDER)

class LocationProviderSelectorTest {

    private fun select(sdkInt: Int, fine: Boolean, coarse: Boolean, enabled: Collection<String> = ALL) =
        LocationProviderSelector.select(sdkInt, fine, coarse, enabled).toSet()

    @Test
    fun noPermissionSelectsNothing() {
        assertEquals(emptySet<String>(), select(SDK_37, fine = false, coarse = false))
        assertEquals(emptySet<String>(), select(SDK_R, fine = false, coarse = false))
    }

    @Test
    fun coarseFromAndroid12SelectsFusedGpsAndNetwork() {
        val expected = setOf(FUSED_PROVIDER, GPS_PROVIDER, NETWORK_PROVIDER)
        assertEquals(expected, select(SDK_S, fine = false, coarse = true))
        assertEquals(expected, select(SDK_37, fine = false, coarse = true))
    }

    @Test
    fun coarseFromAndroid12WithoutNetworkProviderStillSelectsGps() {
        // De-Googled device: AOSP fused never powers up GPS for coarse requests, so GPS must be asked directly
        val expected = setOf(FUSED_PROVIDER, GPS_PROVIDER)
        assertEquals(
            expected,
            select(SDK_37, fine = false, coarse = true, listOf(PASSIVE_PROVIDER, FUSED_PROVIDER, GPS_PROVIDER)),
        )
    }

    @Test
    fun fineBeforeAndroid12SelectsGpsAndNetworkButNotFused() {
        assertEquals(setOf(GPS_PROVIDER, NETWORK_PROVIDER), select(SDK_R, fine = true, coarse = true))
    }

    @Test
    fun coarseOnlyBeforeAndroid12SelectsNetworkOnly() {
        assertEquals(setOf(NETWORK_PROVIDER), select(SDK_R, fine = false, coarse = true))
    }

    @Test
    fun onlyEnabledProvidersAreSelected() {
        assertEquals(setOf(GPS_PROVIDER), select(SDK_R, fine = true, coarse = true, listOf(GPS_PROVIDER)))
        assertEquals(emptySet<String>(), select(SDK_R, fine = false, coarse = true, listOf(GPS_PROVIDER)))
    }

    @Test
    fun passiveAndUnknownProvidersAreNeverSelected() {
        assertEquals(emptySet<String>(), select(SDK_37, fine = true, coarse = true, listOf(PASSIVE_PROVIDER, "custom")))
    }
}
