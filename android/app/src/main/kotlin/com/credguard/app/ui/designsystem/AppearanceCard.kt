package com.credguard.app.ui.designsystem

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.credguard.app.R

@Composable
private fun Choices(@StringRes title: Int, names: List<String>, selected: Int, change: (Int) -> Unit) {
    Text(
        stringResource(title),
        modifier = Modifier.padding(top = 10.dp).semantics { heading() },
        style = MaterialTheme.typography.labelLarge,
    )
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        names.forEachIndexed { index, label ->
            CgChip(
                selected = index == selected,
                onClick = { if (index != selected) change(index) },
                label = { Text(label) },
                modifier = Modifier.semantics { role = Role.RadioButton },
            )
        }
    }
}

@Composable
fun AppearanceCard(value: ThemeTraits, update: (ThemeTraits) -> Unit) {
    CgSectionCard(stringResource(R.string.cg_appearance)) {
        CgSwitchRow(stringResource(R.string.cg_expert), stringResource(R.string.cg_expert_desc), value.expertMode) {
            update(value.copy(expertMode = it))
        }
        Choices(R.string.cg_look, listOf("Material 3 Expressive", "Miuix", "Morphe Glass"), value.style.ordinal) {
            update(value.copy(style = UiStyle.entries[it]))
        }
        Choices(R.string.cg_theme, listOf(R.string.cg_system, R.string.cg_light, R.string.cg_dark,
            R.string.cg_black).map { stringResource(it) }, value.tone.ordinal) {
            update(value.copy(tone = Tone.entries[it]))
        }
        Choices(R.string.cg_palette, listOf("Monet") + listOf(R.string.cg_blue, R.string.cg_jade,
            R.string.cg_plum, R.string.cg_mono).map { stringResource(it) }, value.colorAccents.ordinal) {
            update(value.copy(colorAccents = Accent.entries[it]))
        }
        if (value.style == UiStyle.MORPHE_GLASS) {
            Choices(R.string.cg_background_art, listOf(R.string.cg_none, R.string.cg_mesh, R.string.cg_lava,
                R.string.cg_rings, R.string.cg_grid).map { stringResource(it) }, value.animatedBackground.ordinal) {
                update(value.copy(animatedBackground = Scene.entries[it]))
            }
            CgSwitchRow(stringResource(R.string.cg_blur), "", value.blurEnabled) { update(value.copy(blurEnabled = it)) }
            CgSwitchRow(stringResource(R.string.cg_rim), "", value.outlines) { update(value.copy(outlines = it)) }
        }
        CgSwitchRow(stringResource(R.string.cg_motion), stringResource(R.string.cg_motion_desc),
            value.motion) { update(value.copy(motion = it)) }
    }
}
