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

package com.bobek.compass

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.RequiresPermission
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.bobek.compass.data.AppError
import com.bobek.compass.data.DisplayRotation
import com.bobek.compass.data.LocationStatus
import com.bobek.compass.data.RotationVector
import com.bobek.compass.data.SensorAccuracy
import com.bobek.compass.settings.SettingsRepository
import com.bobek.compass.ui.AppViewModel
import com.bobek.compass.ui.MainContent
import com.bobek.compass.ui.compass.CompassViewModel
import com.bobek.compass.util.LocationProviderSelector
import com.bobek.compass.util.MathUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import jakarta.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "MainActivity"
const val OPTION_INSTRUMENTED_TEST = "OPTION_INSTRUMENTED_TEST"

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val appViewModel: AppViewModel by viewModels()
    internal val compassViewModel: CompassViewModel by viewModels()
    private val accessLocationPermissionRequest = registerAccessLocationPermissionRequest()

    @Inject lateinit var settingsRepository: SettingsRepository

    private var sensorManager: SensorManager? = null
    private var locationManager: LocationManager? = null
    private var locationListener: LocationListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MainContent(
                appViewModel = appViewModel,
                compassViewModel = compassViewModel,
                onLocationReload = ::requestLocation,
            )
        }

        sensorManager = getSystemService(SensorManager::class.java)
        locationManager = getSystemService(LocationManager::class.java)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                compassViewModel.getTrueNorthFlow().collect { trueNorth ->
                    if (trueNorth) handleLocationPermission()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!intent.getBooleanExtra(OPTION_INSTRUMENTED_TEST, false)) {
            registerSensorListener()
        }
    }

    private fun registerSensorListener() {
        val sensorManager =
            sensorManager
                ?: run {
                    Log.w(TAG, "SensorManager not present")
                    showErrorDialog(AppError.SENSOR_MANAGER_NOT_PRESENT)
                    return
                }

        val rotationVectorSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rotationVectorSensor != null) {
            val success =
                sensorManager.registerListener(
                    compassSensorEventListener,
                    rotationVectorSensor,
                    SensorManager.SENSOR_DELAY_FASTEST,
                )
            if (!success) {
                Log.w(TAG, "Could not enable rotation vector sensor")
                showErrorDialog(AppError.ROTATION_VECTOR_SENSOR_FAILED)
            }
        } else {
            Log.w(TAG, "Rotation vector sensor not available")
            showErrorDialog(AppError.ROTATION_VECTOR_SENSOR_NOT_AVAILABLE)
        }

        val magneticFieldSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        if (magneticFieldSensor != null) {
            val success =
                sensorManager.registerListener(
                    compassSensorEventListener,
                    magneticFieldSensor,
                    SensorManager.SENSOR_DELAY_NORMAL,
                )
            if (!success) {
                Log.w(TAG, "Could not enable magnetic field sensor")
                showErrorDialog(AppError.MAGNETIC_FIELD_SENSOR_FAILED)
            }
        } else {
            Log.w(TAG, "Magnetic field sensor not available")
            showErrorDialog(AppError.MAGNETIC_FIELD_SENSOR_NOT_AVAILABLE)
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager?.unregisterListener(compassSensorEventListener)
        stopLocationUpdates()
    }

    private fun setSensorAccuracy(accuracy: Int) {
        val sensorAccuracy =
            when (accuracy) {
                SensorManager.SENSOR_STATUS_NO_CONTACT -> SensorAccuracy.NO_CONTACT
                SensorManager.SENSOR_STATUS_UNRELIABLE -> SensorAccuracy.UNRELIABLE
                SensorManager.SENSOR_STATUS_ACCURACY_LOW -> SensorAccuracy.LOW
                SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> SensorAccuracy.MEDIUM
                SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> SensorAccuracy.HIGH
                else -> SensorAccuracy.NO_CONTACT
            }
        compassViewModel.setSensorAccuracy(sensorAccuracy)
    }

    private fun updateDeviceRotation(event: SensorEvent) {
        val rotationVector = RotationVector(event.values[0], event.values[1], event.values[2])
        val rotationMatrix = MathUtils.remappedRotationMatrix(rotationVector, getDisplayRotation())
        compassViewModel.setDeviceRotation(rotationMatrix)
    }

    private fun updateMagneticField(event: SensorEvent) {
        // Copied, since the framework may reuse the values array and StateFlow would drop the same instance
        val magneticField = event.values.copyOf(3)
        compassViewModel.setMagneticField(magneticField)
    }

    @Suppress("DEPRECATION")
    private fun getDisplayRotation(): DisplayRotation {
        val rotation =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display?.rotation ?: Surface.ROTATION_0
            } else {
                windowManager.defaultDisplay.rotation
            }
        return when (rotation) {
            Surface.ROTATION_90 -> DisplayRotation.ROTATION_90
            Surface.ROTATION_180 -> DisplayRotation.ROTATION_180
            Surface.ROTATION_270 -> DisplayRotation.ROTATION_270
            else -> DisplayRotation.ROTATION_0
        }
    }

    private suspend fun handleLocationPermission() {
        when {
            hasLocationPermission() -> requestLocation()
            compassViewModel.consumeLocationPermissionRequest() -> {
                compassViewModel.setLocationStatus(LocationStatus.LOADING)
                startAccessLocationPermissionRequestWorkflow()
            }
            else -> compassViewModel.setLocationStatus(LocationStatus.PERMISSION_DENIED)
        }
    }

    private suspend fun neverRequestedAccessLocationPermission(): Boolean =
        settingsRepository.getAccessLocationPermissionRequested().first().not()

    private fun hasLocationPermission() = isGranted(ACCESS_COARSE_LOCATION) || isGranted(ACCESS_FINE_LOCATION)

    private fun isGranted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PERMISSION_GRANTED

    private suspend fun startAccessLocationPermissionRequestWorkflow() {
        if (
            neverRequestedAccessLocationPermission() &&
                (ActivityCompat.shouldShowRequestPermissionRationale(this, ACCESS_COARSE_LOCATION) ||
                    ActivityCompat.shouldShowRequestPermissionRationale(this, ACCESS_FINE_LOCATION))
        ) {
            showRequestNotificationsPermissionRationale()
        } else {
            launchAccessLocationPermissionRequest()
        }
    }

    private fun showRequestNotificationsPermissionRationale() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.access_location_permission_rationale_title)
            .setMessage(R.string.access_location_permission_rationale_message)
            .setCancelable(false)
            .setPositiveButton(R.string.ok) { dialog, _ ->
                launchAccessLocationPermissionRequest()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.no_thanks) { dialog, _ ->
                Log.i(TAG, "Continuing without requesting location permission")
                compassViewModel.setLocationStatus(LocationStatus.PERMISSION_DENIED)
                lifecycleScope.launch {
                    settingsRepository.setAccessLocationPermissionRequested(true)
                }
                dialog.dismiss()
            }
            .show()
    }

    private fun launchAccessLocationPermissionRequest() {
        Log.i(TAG, "Requesting location permission")
        accessLocationPermissionRequest.launch(requestedLocationPermissions())
    }

    // Fine is only declared up to Android 11 (see AndroidManifest.xml); from Android 12 on, coarse also covers GPS
    private fun requestedLocationPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(ACCESS_COARSE_LOCATION)
        } else {
            arrayOf(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
        }

    private val compassSensorEventListener =
        object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
                if (sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
                    setSensorAccuracy(accuracy)
                }
            }

            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> updateDeviceRotation(event)
                    Sensor.TYPE_MAGNETIC_FIELD -> updateMagneticField(event)
                }
            }
        }

    private fun registerAccessLocationPermissionRequest() =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            if (permissions.values.any { it }) {
                Log.i(TAG, "Location permission granted")
                requestLocation()
            } else {
                Log.i(TAG, "Location permission denied")
                compassViewModel.setLocationStatus(LocationStatus.PERMISSION_DENIED)
                lifecycleScope.launch {
                    settingsRepository.setAccessLocationPermissionRequested(true)
                }
            }
        }

    fun requestLocation() {
        if (!compassViewModel.getTrueNorthFlow().value) return
        if (intent.getBooleanExtra(OPTION_INSTRUMENTED_TEST, false)) return

        val locationManager =
            locationManager
                ?: run {
                    Log.w(TAG, "LocationManager not present")
                    showErrorDialog(AppError.LOCATION_MANAGER_NOT_PRESENT)
                    return
                }

        stopLocationUpdates()

        if (
            ContextCompat.checkSelfPermission(this, ACCESS_COARSE_LOCATION) != PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, ACCESS_FINE_LOCATION) != PERMISSION_GRANTED
        ) {
            compassViewModel.setLocationStatus(LocationStatus.PERMISSION_DENIED)
            return
        }

        if (!LocationManagerCompat.isLocationEnabled(locationManager)) {
            Log.w(TAG, "Location is disabled")
            compassViewModel.setLocationStatus(LocationStatus.NOT_PRESENT)
            showErrorDialog(AppError.LOCATION_DISABLED)
            return
        }

        val providers = selectLocationProviders(locationManager)
        if (providers.isEmpty()) {
            Log.w(TAG, "No LocationProvider available")
            compassViewModel.setLocationStatus(LocationStatus.NOT_PRESENT)
            showErrorDialog(AppError.NO_LOCATION_PROVIDER_AVAILABLE)
            return
        }

        val hasLocation = applyNewestLastKnownLocation(locationManager, providers)
        if (!hasLocation) compassViewModel.setLocationStatus(LocationStatus.LOADING)
        requestFirstFixFromAll(locationManager, providers, hasLocation)
    }

    private fun selectLocationProviders(locationManager: LocationManager): List<String> =
        LocationProviderSelector.select(
            sdkInt = Build.VERSION.SDK_INT,
            fineGranted = isGranted(ACCESS_FINE_LOCATION),
            coarseGranted = isGranted(ACCESS_COARSE_LOCATION),
            enabledProviders = locationManager.getProviders(true),
        )

    @RequiresPermission(anyOf = [ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION])
    private fun applyNewestLastKnownLocation(locationManager: LocationManager, providers: List<String>): Boolean {
        val location =
            providers.mapNotNull { locationManager.getLastKnownLocation(it) }.maxByOrNull { it.elapsedRealtimeNanos }
                ?: return false
        setLocation(location)
        return true
    }

    @RequiresPermission(anyOf = [ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION])
    private fun requestFirstFixFromAll(
        locationManager: LocationManager,
        providers: List<String>,
        hasLocation: Boolean,
    ) {
        val listener = createLocationListener(providers, hasLocation)
        locationListener = listener
        providers.forEach { locationManager.requestLocationUpdates(it, 0L, 0f, listener, Looper.getMainLooper()) }
    }

    private fun createLocationListener(providers: List<String>, hasLocation: Boolean) =
        object : LocationListenerCompat {
            private val activeProviders = providers.toMutableSet()

            override fun onLocationChanged(location: Location) {
                stopLocationUpdates()
                setLocation(location)
            }

            override fun onProviderDisabled(provider: String) {
                activeProviders.remove(provider)
                if (activeProviders.isNotEmpty()) return
                stopLocationUpdates()
                if (!hasLocation) compassViewModel.setLocationStatus(LocationStatus.NOT_PRESENT)
            }
        }

    private fun stopLocationUpdates() {
        locationListener?.let { locationManager?.removeUpdates(it) }
        locationListener = null
    }

    private fun showErrorDialog(appError: AppError) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.error)
            .setIcon(R.drawable.ic_error)
            .setMessage(getString(R.string.error_message, getString(appError.messageId), appError.name))
            .setPositiveButton(R.string.ok) { dialog, _ -> dialog.dismiss() }
            .show()
    }

    private fun setLocation(location: Location) {
        compassViewModel.setLocation(location)
        compassViewModel.setLocationStatus(LocationStatus.PRESENT)
    }
}
