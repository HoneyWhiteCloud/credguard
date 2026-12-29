package com.credguard.app

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.credguard.app.ui.ExportFormat
import com.credguard.app.ui.components.ExportLogsBottomSheet
import com.credguard.app.ui.theme.CredGuardTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LogExportUiTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var fullAvailable by mutableStateOf(true)
    private var filteredCount by mutableIntStateOf(2)
    private var busy by mutableStateOf(false)
    private val saved = mutableListOf<ExportFormat>()
    private val shared = mutableListOf<ExportFormat>()

    private fun render() {
        compose.setContent {
            CredGuardTheme {
                ExportLogsBottomSheet(
                    filteredCount = filteredCount,
                    fullAvailable = fullAvailable,
                    busy = busy,
                    onDismiss = {},
                    onSaveToDevice = { saved.add(it) },
                    onShare = { shared.add(it) },
                )
            }
        }
    }

    private fun show(@StringRes id: Int) =
        compose.onNodeWithText(context.getString(id)).performScrollTo()

    @Test fun withoutRootOnlyFilteredEventsCanBeSavedOrShared() {
        fullAvailable = false
        render()
        show(R.string.export_format_zip_title).assertIsNotEnabled().assertIsNotSelected()
        show(R.string.export_root_required).assertIsDisplayed()
        show(R.string.export_format_filtered_title).assertIsEnabled().assertIsSelected()
        show(R.string.export_action_save).assertIsEnabled().performClick()
        show(R.string.export_action_share).assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(listOf(ExportFormat.FILTERED_JSONL), saved)
            assertEquals(listOf(ExportFormat.FILTERED_JSONL), shared)
        }
    }

    @Test fun losingRootWithNoMatchesDisablesBothActionsUntilEventsReturn() {
        filteredCount = 0
        render()
        show(R.string.export_format_zip_title).assertIsSelected()
        show(R.string.export_action_save).assertIsEnabled()
        compose.runOnIdle { fullAvailable = false }
        show(R.string.export_format_zip_title).assertIsNotEnabled().assertIsNotSelected()
        show(R.string.export_format_filtered_title).assertIsSelected()
        show(R.string.export_action_save).assertIsNotEnabled()
        show(R.string.export_action_share).assertIsNotEnabled()
        compose.runOnIdle { filteredCount = 1 }
        show(R.string.export_action_save).assertIsEnabled()
        show(R.string.export_action_share).assertIsEnabled()
    }

    @Test fun changingFormatsSendsTheCurrentChoiceToTheRequestedAction() {
        render()
        show(R.string.export_format_filtered_title).performClick()
        show(R.string.export_action_save).performClick()
        show(R.string.export_format_zip_title).performClick()
        show(R.string.export_action_share).performClick()
        compose.runOnIdle {
            assertEquals(listOf(ExportFormat.FILTERED_JSONL), saved)
            assertEquals(listOf(ExportFormat.FULL_ZIP), shared)
            busy = true
        }
        show(R.string.export_action_save).assertIsNotEnabled()
        show(R.string.export_action_share).assertIsNotEnabled()
    }
}
