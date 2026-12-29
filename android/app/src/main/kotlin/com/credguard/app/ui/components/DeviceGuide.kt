package com.credguard.app.ui.components

import com.credguard.app.ui.designsystem.*

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.credguard.app.R
import com.credguard.app.data.*

@Composable
fun DeviceGuide(status: DaemonStatus, initiallyOpen: Boolean = false) {
    val context = LocalContext.current
    val profile = status.oem ?: remember {
        OemCompatibilityManager.detect(Build.MANUFACTURER, Build.BRAND, emptyMap())
    }
    val root = status.rootProfile
    var expanded by rememberSaveable { mutableStateOf(initiallyOpen) }
    val description = stringResource(if (expanded) R.string.edit_expanded else R.string.edit_collapsed)
    val battery = stringResource(if (status.batteryWhitelisted) R.string.cg_battery_ok else R.string.cg_battery_pending)
    CgSectionCard(
        title = stringResource(R.string.cg_device),
        subtitle = "${Build.MODEL} · ${profile.rom}",
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = battery,
                style = MaterialTheme.typography.labelLarge,
                color = if (status.batteryWhitelisted) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.semantics { stateDescription = description },
            ) {
                Text(stringResource(if (expanded) R.string.cg_collapse else R.string.cg_details))
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (expanded) {
            val unknown = stringResource(R.string.cg_unknown)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CgDivider()
                Text("Android ${Build.VERSION.RELEASE} · Linux ${System.getProperty("os.version") ?: unknown}")
                if (status.running) {
                    Text("${status.offsetMode} · ${stringResource(R.string.hero_probes_count, status.attachedProbes)}")
                }
                Text(listOf(root.manager, root.version, root.mount)
                    .filter { it.isNotBlank() && it != "—" }
                    .joinToString(" · ").ifEmpty { "Root · $unknown" })
                Text(
                    stringResource(if (root.confirmedFamily) R.string.cg_identified else R.string.cg_estimated),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (root.details.isNotBlank()) {
                    Text(root.details, style = MaterialTheme.typography.bodySmall)
                }
                Text("SuSFS · " + if (root.susfs) stringResource(R.string.cg_detected) else unknown)
                if (root.apatch) Text(stringResource(R.string.cg_apatch))
                if (profile.vendor == Vendor.SAMSUNG) {
                    Text("KNOX / RKP / UH · " + profile.features.joinToString().ifEmpty { unknown })
                }
                CgDivider()
                Text(stringResource(profile.vendor.guidance), style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CgTonalButton(onClick = { OemCompatibilityManager.open(context, profile.vendor, false) }) {
                        Text(stringResource(R.string.cg_background))
                    }
                    if (profile.vendor == Vendor.XIAOMI) {
                        CgOutlinedButton(onClick = { OemCompatibilityManager.open(context, profile.vendor, true) }) {
                            Text(stringResource(R.string.cg_battery))
                        }
                    }
                }
            }
        }
    }
}
