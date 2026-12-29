package com.credguard.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.credguard.app.data.*
import com.credguard.app.ui.*
import com.credguard.app.ui.components.*
import com.credguard.app.ui.screens.*
import com.credguard.app.ui.theme.CredGuardTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.text.NumberFormat

/** Exercises real composables without a root shell or any changes to the device policy. */
class ControlUiTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var state by mutableStateOf(
        CredGuardUiState(
            rootGranted = true, configLoaded = true, loading = false, showSplash = false,
            status = DaemonStatus(
                running = true, pid = 2831, moduleInstalled = true, batteryWhitelisted = true,
                attachedProbes = 20, baselineCount = 5, selinuxMode = "Enforcing",
                totalEvents = 1, criticalEvents = 1,
            ),
            installedApps = listOf(InstalledAppItem(10182, "Terminal", "org.example.term", false)),
            resolvedApps = mapOf(10182 to ResolvedAppInfo(10182, "Terminal", "org.example.term", false)),
            events = listOf(EventRecord(
                unixTsMs = System.currentTimeMillis(), severity = "critical", comm = "su",
                oldUid = 10182, newUid = 0, event = "uid_escalation", rawJson = "{}",
            )),
        ),
    )

    private fun render(content: @Composable () -> Unit) {
        compose.setContent {
            CredGuardTheme {
                Surface(Modifier.fillMaxSize()) { content() }
            }
        }
    }

    // Optional, app-private captures for visual review on an emulator.
    private fun capture(name: String, dialog: Boolean = false) {
        if (InstrumentationRegistry.getArguments().getString("capture") != "true") return
        val root = if (dialog) compose.onNode(isDialog()) else compose.onRoot()
        val bitmap = root.captureToImage().asAndroidBitmap()
        File(context.cacheDir, "$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun text(id: Int) = compose.onNodeWithText(context.getString(id))

    @Test fun runningStatusOffersStopAndReadFailureOffersRetry() {
        var stop = false
        render {
            OverviewScreen(
                state, rememberLazyListState(), {}, {}, {}, { stop = true }, {}, {}, {}, {}, {}, {}, {}, {},
            )
        }
        capture("overview")
        text(R.string.btn_stop_daemon).performScrollTo().performClick()
        compose.runOnIdle {
            assertTrue(stop)
            state = state.copy(statusReadFailed = true)
        }
        text(R.string.btn_stop_daemon).assertDoesNotExist()
        text(R.string.rd_action_retry).assertIsDisplayed()
    }

    @Test fun scopeAppliesOnlyTheChosenPreset() {
        render {
            ScopeScreen(state, rememberLazyListState(), {
                state = state.withDraft(applyPreset(state.draftConfig, it))
            }, {}, {})
        }
        capture("scope")
        text(R.string.cg_strict).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(PresetId.STRICT, inferPreset(state.draftConfig))
            assertEquals(CredGuardConfig(), state.savedConfig)
        }
    }

    @Test fun pickerCancellationDoesNotChangeTheAllowlist() {
        render {
            PolicyScreen(
                state, rememberLazyListState(), { state = state.withDraft(it(state.draftConfig)) },
                { _, _, _ -> }, {}, {}, {},
            )
        }
        capture("policy")
        text(R.string.btn_pick_installed_app).performScrollTo().performClick()
        compose.onNodeWithText("Terminal").performScrollTo().performClick()
        text(R.string.action_cancel).performClick()
        compose.runOnIdle { assertTrue(state.draftConfig.allowedEscalationUids.isEmpty()) }
        text(R.string.btn_pick_installed_app).performClick()
        compose.onNodeWithText("Terminal").performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.cfg_apply_count, 1)).performClick()
        compose.runOnIdle { assertEquals(listOf(10182), state.draftConfig.allowedEscalationUids) }
    }

    @Test fun switchingLogSourcesAndClearingSearchRestoresEvents() {
        render {
            LogsScreen(
                state = state, listState = rememberLazyListState(),
                onSelectLogSource = { state = state.copy(logSource = it) },
                onSetFilter = {}, onToggleHideSuppressed = {},
                onSearchChange = { state = state.copy(searchQuery = it) },
                onClearFilters = { state = state.copy(searchQuery = "") },
                onRefresh = {}, onOpenExportSheet = {}, onOpenSettings = {}, onRequestClearEvents = {},
                onCopyText = { _, _ -> }, onAllowUidNow = {}, onShowAllForApp = {}, onFocusHandled = {},
            )
        }
        capture("logs")
        text(R.string.logs_uid_escalation).performScrollTo().assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput(context.getString(R.string.logs_uid_escalation))
        compose.onNode(hasText(context.getString(R.string.logs_uid_escalation)) and !hasSetTextAction())
            .performScrollTo().assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextClearance()
        text(R.string.log_tab_by_app).performClick()
        compose.onNodeWithText("Terminal").performScrollTo().assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("missing")
        compose.onNodeWithContentDescription(context.getString(R.string.logs_clear_all)).assertIsNotEnabled()
        text(R.string.rd_action_clear_filters).performScrollTo().performClick()
        compose.onNodeWithText("Terminal").performScrollTo().assertIsDisplayed()
        text(R.string.log_tab_daemon).performClick()
        text(R.string.daemon_log_empty).assertIsDisplayed()
    }

    @Test fun clearWarningDistinguishesTheCurrentFileFromTheLoadedSubset() {
        var dismissed = false
        render {
            ConfirmDialogHost(
                request = ConfirmRequest.ClearEvents(2974, 1000, 3), resolvedApps = emptyMap(),
                onConfirm = { error("Unexpected deletion") }, onDismiss = { dismissed = true },
                onExportFirst = {}, onDiscardAndExit = {},
            )
        }
        text(R.string.rd_dialog_clear_events_body).assertExists()
        val format = NumberFormat.getIntegerInstance(context.resources.configuration.locales[0])
        for (count in listOf(2974, 1000, 3)) {
            compose.onNodeWithText(format.format(count), useUnmergedTree = true).assertExists()
        }
        assertActionAlignment(R.string.rd_action_export_first, R.string.action_cancel, R.string.dialog_clear_events_confirm)
        capture("clear-dialog", dialog = true)
        text(R.string.action_cancel).performScrollTo().performClick()
        compose.runOnIdle { assertTrue(dismissed) }
        assertTrue(context.getString(R.string.action_discard) != context.getString(R.string.action_undo))
    }

    private fun assertActionAlignment(vararg ids: Int) {
        val bounds = ids.map { text(it).fetchSemanticsNode().boundsInRoot }
        val rows = bounds.map { it.center.y.toInt() }.distinct().size
        assertTrue("Unexpected split action rows: $bounds", rows == 1 || rows == ids.size)
        if (rows == 1) {
            assertTrue(bounds.zipWithNext().all { (left, right) -> left.right <= right.left })
        } else {
            assertTrue(bounds.all { kotlin.math.abs(it.center.x - bounds.first().center.x) < 2f })
        }
    }

    @Test fun leavingWithUnsavedChangesKeepsAllActionsAligned() {
        render {
            ConfirmDialogHost(
                request = ConfirmRequest.LeaveUnsaved(5), resolvedApps = emptyMap(),
                onConfirm = {}, onDismiss = {}, onExportFirst = {}, onDiscardAndExit = {},
            )
        }
        assertActionAlignment(R.string.rd_action_discard_exit, R.string.rd_action_keep_editing, R.string.edit_save_and_exit)
    }

    @Test fun notificationChoicesKeepAllActionsAligned() {
        render {
            TestNotifyChoiceDialog(changedCount = 5, onSaveAndTest = {}, onTestSaved = {}, onDismiss = {})
        }
        assertActionAlignment(R.string.rd_action_test_saved, R.string.action_cancel, R.string.rd_action_save_and_test)
    }

    @Test fun exportBeforePruningDoesNotDeleteAnything() {
        var exported = false
        var deleted = false
        render {
            ConfirmDialogHost(
                request = ConfirmRequest.PruneHistory, resolvedApps = emptyMap(),
                onConfirm = { deleted = true }, onDismiss = {},
                onExportFirst = { exported = true }, onDiscardAndExit = {},
            )
        }
        assertActionAlignment(R.string.rd_action_export_first, R.string.action_cancel, R.string.rd_action_prune)
        text(R.string.rd_action_export_first).performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(exported && !deleted) }
    }

    @Test fun invalidDraftCannotBeSavedByTestingNotifications() {
        var usedSaved = false
        render {
            TestNotifyChoiceDialog(
                changedCount = 1, saveIssue = "UID",
                onSaveAndTest = { error("Invalid draft") },
                onTestSaved = { usedSaved = true }, onDismiss = {},
            )
        }
        text(R.string.rd_action_save_and_test).assertDoesNotExist()
        text(R.string.rd_action_test_saved).assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(usedSaved) }
    }

    @Test fun emptyFilterCannotBeSharedAsAnEmptyFile() {
        render {
            ExportLogsBottomSheet(
                filteredCount = 0, busy = false, onDismiss = {},
                onSaveToDevice = {}, onShare = {},
            )
        }
        text(R.string.export_format_filtered_title).performScrollTo().performClick()
        text(R.string.export_no_matches).performScrollTo().assertIsDisplayed()
        text(R.string.export_action_share).performScrollTo().assertIsNotEnabled()
        text(R.string.export_format_zip_title).performScrollTo().performClick()
        text(R.string.export_action_save).performScrollTo().assertIsEnabled()
    }

    @Test fun invalidInputSurvivesRemovalAndCanBeCorrected() {
        val id = R.string.input_uid_min
        var visible by mutableStateOf(true)
        render {
            if (visible) {
                val tracker = InputValidityTracker(state.invalidNumbers) { field, raw ->
                    val invalid = state.invalidNumbers
                    state = state.copy(invalidNumbers = if (raw == null) invalid - field else invalid + (field to raw))
                }
                CompositionLocalProvider(LocalInputValidity provides tracker) {
                    NumberInputField(id, state.draftConfig.uidMin.toLong(), {
                        state = state.withDraft(state.draftConfig.copy(uidMin = it.toInt()))
                    }, min = 1L, max = 99999L)
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextReplacement("999999")
        compose.runOnIdle { visible = false }
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(state.hasEdits)
            assertEquals(10000, state.draftConfig.uidMin)
            visible = true
        }
        compose.onNodeWithText("999999").performTextReplacement("12345")
        compose.runOnIdle {
            assertTrue(state.invalidNumbers.isEmpty())
            assertEquals(12345, state.draftConfig.uidMin)
        }
    }
}
