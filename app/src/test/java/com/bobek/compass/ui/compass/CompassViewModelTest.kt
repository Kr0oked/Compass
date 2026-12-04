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

package com.bobek.compass.ui.compass

import android.location.Location
import com.bobek.compass.data.AppNightMode
import com.bobek.compass.data.CompassReading
import com.bobek.compass.data.CompassRegime
import com.bobek.compass.data.LocationStatus
import com.bobek.compass.data.SensorAccuracy
import com.bobek.compass.settings.SettingsRepository
import com.bobek.compass.util.rotationMatrix
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private val DEBOUNCE = 1.seconds
private val SENSOR_ACCURACY_DEBOUNCE = 1.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class CompassViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher(TestCoroutineScheduler())

    private lateinit var fakeSettingsRepository: FakeSettingsRepository
    private lateinit var viewModel: CompassViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeSettingsRepository = FakeSettingsRepository()
        viewModel = CompassViewModel(fakeSettingsRepository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // Initial state

    @Test
    fun initialCompassReading() {
        assertEquals(CompassReading.INITIAL, viewModel.getCompassReadingFlow().value)
    }

    @Test
    fun initialSensorAccuracy() {
        assertEquals(SensorAccuracy.UNKNOWN, viewModel.getSensorAccuracyFlow().value)
    }

    @Test
    fun initialShouldAutoShowSensorStatusDialog() {
        assertFalse(viewModel.getShouldAutoShowSensorStatusDialogFlow().value)
    }

    @Test
    fun initialLocation() {
        assertNull(viewModel.getLocationFlow().value)
    }

    @Test
    fun initialLocationStatus() {
        assertEquals(LocationStatus.NOT_PRESENT, viewModel.getLocationStatusFlow().value)
    }

    // Settings loaded from repository on init

    @Test
    fun trueNorthLoadedFromSettings() {
        assertTrue(viewModel.getTrueNorthFlow().value)
    }

    @Test
    fun hapticFeedbackLoadedFromSettings() {
        assertTrue(viewModel.getHapticFeedbackFlow().value)
    }

    @Test
    fun screenOrientationLockedLoadedFromSettings() {
        assertTrue(viewModel.getScreenOrientationLocked().value)
    }

    @Test
    fun sightingModeLoadedFromSettings() =
        runTest(testDispatcher) {
            val settings = FakeSettingsRepository(sightingMode = false)
            val customViewModel = CompassViewModel(settings)
            assertFalse(customViewModel.getSightingModeFlow().value)
        }

    @Test
    fun autoShowSensorStatusDialogEnabledLoadedFromSettings() =
        runTest(testDispatcher) {
            val settings = FakeSettingsRepository(autoShowSensorStatusDialogEnabled = false)
            val customViewModel = CompassViewModel(settings)
            assertFalse(customViewModel.getAutoShowSensorStatusDialogEnabledFlow().value)
        }

    @Test
    fun showMagneticFieldStrengthLoadedFromSettings() =
        runTest(testDispatcher) {
            val settings = FakeSettingsRepository(showMagneticFieldStrength = true)
            val customViewModel = CompassViewModel(settings)
            assertTrue(customViewModel.getShowMagneticFieldStrengthFlow().value)
        }

    // Setters update flows immediately

    @Test
    fun setDeviceRotationUpdatesCompassReading() =
        runTest(testDispatcher) {
            viewModel.setDeviceRotation(rotationMatrix(yawDegrees = 90.0f))
            advanceUntilIdle()

            val reading = viewModel.getCompassReadingFlow().value
            assertEquals(CompassRegime.ROSE, reading.regime)
            assertEquals(90.0f, reading.azimuth.degrees, 0.5f)
        }

    @Test
    fun setDeviceRotationFaceDownSelectsHintRegime() =
        runTest(testDispatcher) {
            viewModel.setDeviceRotation(rotationMatrix(pitchDegrees = 180.0f))
            advanceUntilIdle()

            assertEquals(CompassRegime.HINT, viewModel.getCompassReadingFlow().value.regime)
        }

    @Test
    fun setSensorAccuracyUpdatesFlow() =
        runTest(testDispatcher) {
            viewModel.setSensorAccuracy(SensorAccuracy.HIGH)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)
            assertEquals(SensorAccuracy.HIGH, viewModel.getSensorAccuracyFlow().value)
        }

    // Sensor accuracy is debounced

    @Test
    fun transientAccuracyBlipNeverReachesSensorAccuracyFlow() =
        runTest(testDispatcher) {
            viewModel.setSensorAccuracy(SensorAccuracy.LOW)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE - 1.milliseconds)
            viewModel.setSensorAccuracy(SensorAccuracy.HIGH)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)

            assertEquals(SensorAccuracy.HIGH, viewModel.getSensorAccuracyFlow().value)
        }

    // Auto-show sensor status dialog

    @Test
    fun droppingBelowHighAutoShowsSensorStatusDialog() =
        runTest(testDispatcher) {
            viewModel.setSensorAccuracy(SensorAccuracy.LOW)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)
            assertTrue(viewModel.getShouldAutoShowSensorStatusDialogFlow().value)
        }

    @Test
    fun mediumAccuracyAlsoAutoShowsSensorStatusDialog() =
        runTest(testDispatcher) {
            viewModel.setSensorAccuracy(SensorAccuracy.MEDIUM)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)
            assertTrue(viewModel.getShouldAutoShowSensorStatusDialogFlow().value)
        }

    @Test
    fun onSensorStatusDialogAutoShownResetsFlow() =
        runTest(testDispatcher) {
            viewModel.setSensorAccuracy(SensorAccuracy.LOW)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)
            viewModel.onSensorStatusDialogAutoShown()
            assertFalse(viewModel.getShouldAutoShowSensorStatusDialogFlow().value)
        }

    @Test
    fun transientAccuracyBlipDoesNotAutoShowSensorStatusDialog() =
        runTest(testDispatcher) {
            // Mirrors a screen rotation: accuracy dips and recovers before the debounce settles
            viewModel.setSensorAccuracy(SensorAccuracy.LOW)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE - 1.milliseconds)
            viewModel.setSensorAccuracy(SensorAccuracy.HIGH)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)

            assertFalse(viewModel.getShouldAutoShowSensorStatusDialogFlow().value)
        }

    @Test
    fun oscillatingBetweenWarningLevelsOnlyAutoShowsOnce() =
        runTest(testDispatcher) {
            viewModel.setSensorAccuracy(SensorAccuracy.LOW)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)
            viewModel.onSensorStatusDialogAutoShown()

            viewModel.setSensorAccuracy(SensorAccuracy.MEDIUM)
            viewModel.setSensorAccuracy(SensorAccuracy.UNRELIABLE)
            viewModel.setSensorAccuracy(SensorAccuracy.LOW)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)

            assertFalse(viewModel.getShouldAutoShowSensorStatusDialogFlow().value)
        }

    @Test
    fun recoveringToHighRearmsAutoShowForNextDrop() =
        runTest(testDispatcher) {
            viewModel.setSensorAccuracy(SensorAccuracy.LOW)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)
            viewModel.onSensorStatusDialogAutoShown()

            viewModel.setSensorAccuracy(SensorAccuracy.HIGH)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)
            viewModel.setSensorAccuracy(SensorAccuracy.MEDIUM)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)

            assertTrue(viewModel.getShouldAutoShowSensorStatusDialogFlow().value)
        }

    @Test
    fun highAccuracyNeverAutoShowsSensorStatusDialog() =
        runTest(testDispatcher) {
            viewModel.setSensorAccuracy(SensorAccuracy.HIGH)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)
            assertFalse(viewModel.getShouldAutoShowSensorStatusDialogFlow().value)
        }

    @Test
    fun locationPermissionRequestIsDueOncePerAppStart() {
        assertTrue(viewModel.consumeLocationPermissionRequest())
        assertFalse(viewModel.consumeLocationPermissionRequest())
    }

    @Test
    fun switchingTrueNorthOnMakesLocationPermissionRequestDueAgain() {
        viewModel.consumeLocationPermissionRequest()
        viewModel.setTrueNorth(false)
        viewModel.setTrueNorth(true)
        assertTrue(viewModel.consumeLocationPermissionRequest())
        assertFalse(viewModel.consumeLocationPermissionRequest())
    }

    @Test
    fun keepingTrueNorthOnDoesNotMakeLocationPermissionRequestDue() {
        viewModel.consumeLocationPermissionRequest()
        viewModel.setTrueNorth(true)
        assertFalse(viewModel.consumeLocationPermissionRequest())
    }

    @Test
    fun setTrueNorthUpdatesFlow() {
        viewModel.setTrueNorth(false)
        assertFalse(viewModel.getTrueNorthFlow().value)
    }

    @Test
    fun setHapticFeedbackUpdatesFlow() {
        viewModel.setHapticFeedback(false)
        assertFalse(viewModel.getHapticFeedbackFlow().value)
    }

    @Test
    fun setScreenOrientationLockedUpdatesFlow() {
        viewModel.setScreenOrientationLocked(false)
        assertFalse(viewModel.getScreenOrientationLocked().value)
    }

    @Test
    fun setSightingModeUpdatesFlow() {
        viewModel.setSightingMode(false)
        assertFalse(viewModel.getSightingModeFlow().value)
    }

    @Test
    fun setAutoShowSensorStatusDialogEnabledUpdatesFlow() {
        viewModel.setAutoShowSensorStatusDialogEnabled(false)
        assertFalse(viewModel.getAutoShowSensorStatusDialogEnabledFlow().value)
    }

    // Sighting mode setting affects regime selection

    @Test
    fun sightingModeDisabledKeepsRoseWhenUpright() =
        runTest(testDispatcher) {
            viewModel.setSightingMode(false)
            viewModel.setDeviceRotation(rotationMatrix(pitchDegrees = 90.0f))
            advanceUntilIdle()

            assertEquals(CompassRegime.ROSE, viewModel.getCompassReadingFlow().value.regime)
        }

    @Test
    fun sightingModeEnabledEntersSightingWhenUpright() =
        runTest(testDispatcher) {
            viewModel.setDeviceRotation(rotationMatrix(pitchDegrees = 90.0f))
            advanceUntilIdle()

            assertEquals(CompassRegime.SIGHTING, viewModel.getCompassReadingFlow().value.regime)
        }

    // Auto-show sensor status dialog setting gates the popup

    @Test
    fun autoShowSensorStatusDialogDisabledSuppressesPopup() =
        runTest(testDispatcher) {
            viewModel.setAutoShowSensorStatusDialogEnabled(false)
            viewModel.setSensorAccuracy(SensorAccuracy.LOW)
            advanceTimeBy(SENSOR_ACCURACY_DEBOUNCE + 1.milliseconds)

            assertFalse(viewModel.getShouldAutoShowSensorStatusDialogFlow().value)
        }

    @Test
    fun setShowMagneticFieldStrengthUpdatesFlow() {
        viewModel.setShowMagneticFieldStrength(true)
        assertTrue(viewModel.getShowMagneticFieldStrengthFlow().value)
    }

    // Magnetic field strength

    @Test
    fun magneticFieldStrengthIsNullUntilFirstSample() {
        assertNull(viewModel.getMagneticFieldStrengthFlow().value)
    }

    @Test
    fun magneticFieldStrengthIsMagnitudeOfFirstSampleThenSmoothed() =
        runTest(testDispatcher) {
            viewModel.setMagneticField(floatArrayOf(30f, 40f, 0f))
            advanceUntilIdle()
            assertEquals(50f, viewModel.getMagneticFieldStrengthFlow().value!!, 0.001f)

            viewModel.setMagneticField(floatArrayOf(0f, 0f, 90f))
            advanceUntilIdle()
            val strength = viewModel.getMagneticFieldStrengthFlow().value!!
            assertTrue("Expected smoothing between 50 and 90, was $strength", strength > 50f && strength < 90f)
        }

    @Test
    fun expectedMagneticFieldStrengthIsNullWithoutLocation() {
        assertNull(viewModel.getExpectedMagneticFieldStrengthFlow().value)
    }

    @Test
    fun expectedMagneticFieldStrengthFollowsLocationRegardlessOfTrueNorth() =
        runTest(testDispatcher) {
            viewModel.setLocation(Location("test"))
            advanceUntilIdle()
            assertNotNull(viewModel.getExpectedMagneticFieldStrengthFlow().value)

            viewModel.setTrueNorth(false)
            advanceUntilIdle()
            assertNotNull(viewModel.getExpectedMagneticFieldStrengthFlow().value)
        }

    @Test
    fun setLocationUpdatesFlow() {
        val location = Location("test")
        viewModel.setLocation(location)
        assertSame(location, viewModel.getLocationFlow().value)
    }

    @Test
    fun setLocationStatusUpdatesFlow() {
        viewModel.setLocationStatus(LocationStatus.PRESENT)
        assertEquals(LocationStatus.PRESENT, viewModel.getLocationStatusFlow().value)
    }

    // Settings persistence after debounce

    @Test
    fun trueNorthIsPersistedToSettingsAfterDebounce() =
        runTest(testDispatcher) {
            viewModel.setTrueNorth(false)
            advanceTimeBy(DEBOUNCE + 1.milliseconds)
            assertFalse(fakeSettingsRepository.trueNorthValue)
        }

    @Test
    fun hapticFeedbackIsPersistedToSettingsAfterDebounce() =
        runTest(testDispatcher) {
            viewModel.setHapticFeedback(false)
            advanceTimeBy(DEBOUNCE + 1.milliseconds)
            assertFalse(fakeSettingsRepository.hapticFeedbackValue)
        }

    @Test
    fun screenOrientationLockedIsPersistedToSettingsAfterDebounce() =
        runTest(testDispatcher) {
            viewModel.setScreenOrientationLocked(false)
            advanceTimeBy(DEBOUNCE + 1.milliseconds)
            assertFalse(fakeSettingsRepository.screenOrientationLockedValue)
        }

    @Test
    fun sightingModeIsPersistedToSettingsAfterDebounce() =
        runTest(testDispatcher) {
            viewModel.setSightingMode(false)
            advanceTimeBy(DEBOUNCE + 1.milliseconds)
            assertFalse(fakeSettingsRepository.sightingModeValue)
        }

    @Test
    fun autoShowSensorStatusDialogEnabledIsPersistedToSettingsAfterDebounce() =
        runTest(testDispatcher) {
            viewModel.setAutoShowSensorStatusDialogEnabled(false)
            advanceTimeBy(DEBOUNCE + 1.milliseconds)
            assertFalse(fakeSettingsRepository.autoShowSensorStatusDialogEnabledValue)
        }

    @Test
    fun showMagneticFieldStrengthIsPersistedToSettingsAfterDebounce() =
        runTest(testDispatcher) {
            viewModel.setShowMagneticFieldStrength(true)
            advanceTimeBy(DEBOUNCE + 1.milliseconds)
            assertTrue(fakeSettingsRepository.showMagneticFieldStrengthValue)
        }

    @Test
    fun rapidChangesOnlyPersistLastValueAfterDebounce() =
        runTest(testDispatcher) {
            viewModel.setTrueNorth(false)
            advanceTimeBy(DEBOUNCE - 1.milliseconds)
            // Debounce not expired yet, repository not yet updated
            assertTrue(fakeSettingsRepository.trueNorthValue)

            viewModel.setTrueNorth(true)
            advanceTimeBy(DEBOUNCE + 1.milliseconds)
            // Only the last value is persisted
            assertTrue(fakeSettingsRepository.trueNorthValue)
        }
}

private class FakeSettingsRepository(
    sightingMode: Boolean = true,
    autoShowSensorStatusDialogEnabled: Boolean = true,
    showMagneticFieldStrength: Boolean = false,
) : SettingsRepository {

    private val trueNorthFlow = MutableStateFlow(true)
    private val hapticFeedbackFlow = MutableStateFlow(true)
    private val screenOrientationLockedFlow = MutableStateFlow(true)
    private val sightingModeFlow = MutableStateFlow(sightingMode)
    private val autoShowSensorStatusDialogEnabledFlow = MutableStateFlow(autoShowSensorStatusDialogEnabled)
    private val showMagneticFieldStrengthFlow = MutableStateFlow(showMagneticFieldStrength)
    private val accessLocationPermissionRequestedFlow = MutableStateFlow(false)

    val trueNorthValue
        get() = trueNorthFlow.value

    val hapticFeedbackValue
        get() = hapticFeedbackFlow.value

    val screenOrientationLockedValue
        get() = screenOrientationLockedFlow.value

    val sightingModeValue
        get() = sightingModeFlow.value

    val autoShowSensorStatusDialogEnabledValue
        get() = autoShowSensorStatusDialogEnabledFlow.value

    val showMagneticFieldStrengthValue
        get() = showMagneticFieldStrengthFlow.value

    override fun getTrueNorth(): Flow<Boolean> = trueNorthFlow

    override suspend fun setTrueNorth(trueNorth: Boolean) {
        trueNorthFlow.value = trueNorth
    }

    override fun getHapticFeedback(): Flow<Boolean> = hapticFeedbackFlow

    override suspend fun setHapticFeedback(hapticFeedback: Boolean) {
        hapticFeedbackFlow.value = hapticFeedback
    }

    override fun getScreenOrientationLocked(): Flow<Boolean> = screenOrientationLockedFlow

    override suspend fun setScreenOrientationLocked(screenOrientationLocked: Boolean) {
        screenOrientationLockedFlow.value = screenOrientationLocked
    }

    override fun getSightingMode(): Flow<Boolean> = sightingModeFlow

    override suspend fun setSightingMode(sightingMode: Boolean) {
        sightingModeFlow.value = sightingMode
    }

    override fun getAutoShowSensorStatusDialogEnabled(): Flow<Boolean> = autoShowSensorStatusDialogEnabledFlow

    override suspend fun setAutoShowSensorStatusDialogEnabled(autoShowSensorStatusDialogEnabled: Boolean) {
        autoShowSensorStatusDialogEnabledFlow.value = autoShowSensorStatusDialogEnabled
    }

    override fun getShowMagneticFieldStrength(): Flow<Boolean> = showMagneticFieldStrengthFlow

    override suspend fun setShowMagneticFieldStrength(showMagneticFieldStrength: Boolean) {
        showMagneticFieldStrengthFlow.value = showMagneticFieldStrength
    }

    override fun getNightMode(): Flow<AppNightMode> = MutableStateFlow(AppNightMode.FOLLOW_SYSTEM)

    override suspend fun setNightMode(nightMode: AppNightMode) = Unit

    override fun getAccessLocationPermissionRequested(): Flow<Boolean> = accessLocationPermissionRequestedFlow

    override suspend fun setAccessLocationPermissionRequested(accessLocationPermissionRequested: Boolean) {
        accessLocationPermissionRequestedFlow.value = accessLocationPermissionRequested
    }
}
