package com.example.core.reliability

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Defines where Red T-Rex Recorder automatically redirects the user right after screen capture starts.
 */
enum class AfterStartAction(val id: String, val label: String) {
    NONE("none", "Stay in app"),
    HOME("home", "Home screen"),
    APP("app", "Selected app");

    companion object {
        fun fromId(id: String): AfterStartAction =
            entries.firstOrNull { it.id == id } ?: HOME
    }
}

data class LaunchableApp(
    val packageName: String,
    val label: String,
)

/**
 * Play-policy-compliant helper using `<queries>` MAIN/LAUNCHER visibility (no QUERY_ALL_PACKAGES)
 * to list installed apps and redirect to either the Android Home screen or a chosen app.
 */
object AppRedirectHelper {

    fun listLaunchableApps(context: Context): List<LaunchableApp> {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }
        }.getOrDefault(emptyList())

        return resolved
            .asSequence()
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg).ifBlank { pkg }
                LaunchableApp(packageName = pkg, label = label)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    fun performRedirect(
        context: Context,
        actionId: String,
        targetPackage: String,
    ): Boolean {
        return when (AfterStartAction.fromId(actionId)) {
            AfterStartAction.NONE -> false
            AfterStartAction.HOME -> launchHome(context)
            AfterStartAction.APP -> {
                if (targetPackage.isBlank() || targetPackage == context.packageName) {
                    launchHome(context)
                } else {
                    val intent = runCatching {
                        context.packageManager.getLaunchIntentForPackage(targetPackage)
                    }.getOrNull()
                    if (intent != null) {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                        runCatching {
                            context.startActivity(intent)
                            true
                        }.getOrElse { launchHome(context) }
                    } else {
                        launchHome(context)
                    }
                }
            }
        }
    }

    fun launchHome(context: Context): Boolean {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return runCatching {
            context.startActivity(homeIntent)
            true
        }.getOrDefault(false)
    }
}
