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

/**
 * Picks the location providers to listen to at once for the one-shot fix behind true north; the first fix wins.
 *
 * Provider names match the `LocationManager` constants, but are repeated here so this stays free of Android
 * dependencies and unit-testable on the JVM.
 */
object LocationProviderSelector {

    const val GPS_PROVIDER = "gps"
    const val NETWORK_PROVIDER = "network"
    const val FUSED_PROVIDER = "fused"

    /** `Build.VERSION_CODES.S`: from here on, coarse permission may use every provider, with fixes coarsened. */
    private const val SDK_S = 31

    /**
     * Returns the [enabledProviders] worth listening to, given the device's [sdkInt] and the granted permissions.
     *
     * GPS is included even with only coarse permission from Android 12 on: without Google Play services the AOSP fused
     * provider never powers up GPS for such requests, so on a device without a network provider GPS is the only source
     * of a fix. Before Android 12, GPS needs fine permission. The fused provider is only public from Android 12 on. The
     * passive provider is never used, since it only relays fixes requested by others.
     */
    fun select(
        sdkInt: Int,
        fineGranted: Boolean,
        coarseGranted: Boolean,
        enabledProviders: Collection<String>,
    ): List<String> {
        if (!fineGranted && !coarseGranted) return emptyList()
        val coarseAllowsAllProviders = sdkInt >= SDK_S
        return enabledProviders
            .filter { provider ->
                when (provider) {
                    FUSED_PROVIDER -> sdkInt >= SDK_S
                    GPS_PROVIDER -> fineGranted || coarseAllowsAllProviders
                    NETWORK_PROVIDER -> true
                    else -> false
                }
            }
            .distinct()
    }
}
