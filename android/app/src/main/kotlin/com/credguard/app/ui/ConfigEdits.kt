package com.credguard.app.ui

import com.credguard.app.R
import com.credguard.app.data.CredGuardConfig
import com.credguard.app.data.PresetId
import com.credguard.app.data.applyPreset

internal const val ANDROID_USER_OFFSET = 100_000

// Mirrors Config::is_allowed. Only app IDs match across profiles, never a full secondary UID.
internal fun Collection<Int>.allowsEscalationUid(uid: Int): Boolean =
    uid in this || (uid >= ANDROID_USER_OFFSET && uid % ANDROID_USER_OFFSET in this)

private val packageChars = Regex("[a-zA-Z0-9._]*")

internal val CredGuardConfig.validNotifyPackage: Boolean
    get() = packageChars.matches(notifyAppPackage.trim())

private val presetFields = setOf(
    R.string.input_uid_min,
    R.string.input_uid_max,
    R.string.input_target_uid_max,
    R.string.input_rate_limit_secs,
    R.string.cfg_selinux_poll,
    R.string.input_integrity_poll_secs,
)

internal val CredGuardUiState.hasInvalidPresetInput: Boolean
    get() = invalidNumbers.keys.any { it in presetFields }

/** The old valid number can equal the preset even though its editor now contains invalid text. */
internal fun CredGuardUiState.withPreset(preset: PresetId): CredGuardUiState = copy(
    draftConfig = applyPreset(draftConfig, preset),
    invalidNumbers = invalidNumbers - presetFields,
)

/** Write acknowledgement must not overwrite edits made while the root command was running. */
internal fun CredGuardUiState.withSavedDraft(
    submitted: CredGuardConfig,
    saved: CredGuardConfig,
    exitOnSuccess: Boolean = false,
): CredGuardUiState = copy(
    savedConfig = saved,
    draftConfig = if (draftConfig == submitted) saved else draftConfig,
    exitAfterSave = exitOnSuccess && draftConfig == submitted && invalidNumbers.isEmpty(),
)
