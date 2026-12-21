package com.example.core.reliability

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

data class OemBatteryGuidance(
    val manufacturer: String,
    val isAggressiveOem: Boolean,
    val title: String,
    val steps: List<String>,
    val isIgnoringBatteryOptimizations: Boolean,
)

object BatteryAndOemHelper {

    fun inspect(context: Context): OemBatteryGuidance {
        val manufacturer = Build.MANUFACTURER.lowercase()
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoring = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false

        return when {
            manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") -> {
                OemBatteryGuidance(
                    manufacturer = Build.MANUFACTURER,
                    isAggressiveOem = true,
                    title = "MIUI / HyperOS Reliability Setup",
                    steps = listOf(
                        "Open App Info > Battery Saver and choose 'No restrictions'.",
                        "Enable 'Autostart' so the recording service is not killed during long sessions.",
                        "Lock Capture Studio in Recents if switching apps during screen capture.",
                        "Keep MIUI Game Turbo / memory cleaner from force-stopping active media notifications.",
                    ),
                    isIgnoringBatteryOptimizations = ignoring,
                )
            }
            manufacturer.contains("samsung") -> {
                OemBatteryGuidance(
                    manufacturer = Build.MANUFACTURER,
                    isAggressiveOem = true,
                    title = "Samsung One UI Battery Setup",
                    steps = listOf(
                        "Open App Info > Battery and select 'Unrestricted'.",
                        "Ensure Capture Studio is excluded from 'Sleeping apps' and 'Deep sleeping apps'.",
                    ),
                    isIgnoringBatteryOptimizations = ignoring,
                )
            }
            manufacturer.contains("oneplus") || manufacturer.contains("oppo") || manufacturer.contains("realme") -> {
                OemBatteryGuidance(
                    manufacturer = Build.MANUFACTURER,
                    isAggressiveOem = true,
                    title = "${Build.MANUFACTURER} Background Stability Setup",
                    steps = listOf(
                        "Open App Info > Battery usage and allow background activity.",
                        "Disable 'Optimize battery use' for uninterrupted long captures.",
                    ),
                    isIgnoringBatteryOptimizations = ignoring,
                )
            }
            manufacturer.contains("vivo") || manufacturer.contains("iqoo") -> {
                OemBatteryGuidance(
                    manufacturer = Build.MANUFACTURER,
                    isAggressiveOem = true,
                    title = "OriginOS / FuntouchOS Setup",
                    steps = listOf(
                        "Enable 'High background power consumption' for Capture Studio.",
                        "Allow 'Autostart' in iManager if recording long sessions.",
                    ),
                    isIgnoringBatteryOptimizations = ignoring,
                )
            }
            else -> {
                OemBatteryGuidance(
                    manufacturer = Build.MANUFACTURER,
                    isAggressiveOem = false,
                    title = "Standard Android Battery Settings",
                    steps = listOf(
                        "Set Battery usage to 'Unrestricted' in App Info for long screen recordings.",
                        "Keep Capture Studio's persistent recording notification active.",
                    ),
                    isIgnoringBatteryOptimizations = ignoring,
                )
            }
        }
    }

    fun openBatterySettingsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun openGeneralBatterySaverIntent(): Intent {
        return Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
