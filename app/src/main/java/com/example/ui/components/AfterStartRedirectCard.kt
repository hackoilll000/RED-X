package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StayCurrentPortrait
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.data.StudioSettings
import com.example.core.reliability.AfterStartAction
import com.example.core.reliability.AppRedirectHelper
import com.example.core.reliability.LaunchableApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Compact selector for what happens right after screen recording starts:
 * redirect to Home screen, open a specific chosen app, or stay inside Red T-Rex Recorder.
 */
@Composable
fun AfterStartRedirectCard(
    settings: StudioSettings,
    onSelect: (action: String, targetPackage: String, targetLabel: String) -> Unit,
) {
    val context = LocalContext.current
    val current = AfterStartAction.fromId(settings.afterStartAction)
    var showAppPicker by remember { mutableStateOf(false) }

    StudioCard {
        Text("After Recording Starts", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "Automatically jump to your Home screen or chosen app as soon as capture starts.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AfterStartAction.entries.forEach { action ->
                val icon = when (action) {
                    AfterStartAction.HOME -> Icons.Outlined.Home
                    AfterStartAction.APP -> Icons.Outlined.Apps
                    AfterStartAction.NONE -> Icons.Outlined.StayCurrentPortrait
                }
                FilterChip(
                    selected = current == action,
                    onClick = {
                        if (action == AfterStartAction.APP) {
                            showAppPicker = true
                        } else {
                            onSelect(action.id, "", "")
                        }
                    },
                    leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(action.label) },
                    modifier = Modifier.testTag("after_start_chip_${action.id}"),
                )
            }
        }
        if (current == AfterStartAction.APP) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { showAppPicker = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("after_start_choose_app_btn"),
            ) {
                Icon(Icons.Outlined.Apps, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (settings.afterStartTargetLabel.isNotBlank()) {
                        "Target app: ${settings.afterStartTargetLabel}"
                    } else {
                        "Choose target app"
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (showAppPicker) {
        var loading by remember { mutableStateOf(true) }
        var apps by remember { mutableStateOf<List<LaunchableApp>>(emptyList()) }
        var query by remember { mutableStateOf("") }

        LaunchedEffect(Unit) {
            apps = withContext(Dispatchers.IO) { AppRedirectHelper.listLaunchableApps(context) }
            loading = false
        }

        val filtered = remember(apps, query) {
            if (query.isBlank()) apps
            else apps.filter {
                it.label.contains(query, ignoreCase = true) ||
                    it.packageName.contains(query, ignoreCase = true)
            }
        }

        AlertDialog(
            onDismissRequest = { showAppPicker = false },
            title = { Text("Select app to open") },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Search apps") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    when {
                        loading -> Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        }
                        filtered.isEmpty() -> Text(
                            text = "No matching launchable apps found.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                        else -> LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp),
                        ) {
                            items(filtered, key = { it.packageName }) { app ->
                                val selected = app.packageName == settings.afterStartTargetPackage
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable {
                                            onSelect(AfterStartAction.APP.id, app.packageName, app.label)
                                            showAppPicker = false
                                        }
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = app.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = app.packageName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.secondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAppPicker = false }) { Text("Close") }
            },
        )
    }
}
