package com.example.core.permissions

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

data class PermissionSnapshot(
    val audioGranted: Boolean,
    val cameraGranted: Boolean,
    val notificationsGranted: Boolean,
    val overlayGranted: Boolean,
    val legacyStorageGranted: Boolean,
    val batteryUnrestricted: Boolean,
    val requiresLegacyStorage: Boolean,
    val requiresNotificationPermission: Boolean,
    val internalAudioSupported: Boolean,
    val singleAppCaptureSupported: Boolean,
) {
    val allRuntimeGranted: Boolean
        get() = audioGranted && cameraGranted && notificationsGranted && legacyStorageGranted

    val allSetupComplete: Boolean
        get() = allRuntimeGranted && overlayGranted && batteryUnrestricted
}

object PermissionHelper {

    fun snapshot(context: Context): PermissionSnapshot {
        val audio = isGranted(context, Manifest.permission.RECORD_AUDIO)
        val camera = isGranted(context, Manifest.permission.CAMERA)
        val reqNotif = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val notif = if (reqNotif) {
            isGranted(context, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
        val overlay = Settings.canDrawOverlays(context)
        val reqLegacyStorage = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
        val legacyStorage = if (reqLegacyStorage) {
            isGranted(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            true
        }
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryUnrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false

        return PermissionSnapshot(
            audioGranted = audio,
            cameraGranted = camera,
            notificationsGranted = notif,
            overlayGranted = overlay,
            legacyStorageGranted = legacyStorage,
            batteryUnrestricted = batteryUnrestricted,
            requiresLegacyStorage = reqLegacyStorage,
            requiresNotificationPermission = reqNotif,
            internalAudioSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
            singleAppCaptureSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
        )
    }

    /**
     * Returns all standard runtime permissions required for the current Android API level
     * so they can be requested together upfront in a single user prompt.
     */
    fun requiredRuntimePermissions(): Array<String> {
        val list = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            list.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        return list.toTypedArray()
    }

    fun isGranted(context: Context, permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun overlaySettingsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    @SuppressLint("BatteryLife")
    fun ignoreBatteryOptimizationsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun appDetailsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun developerOptionsIntent(): Intent {
        return Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
