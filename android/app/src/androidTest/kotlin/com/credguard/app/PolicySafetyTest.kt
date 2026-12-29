package com.credguard.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import com.credguard.app.ui.ConfirmRequest
import com.credguard.app.ui.components.ChipListEditor
import com.credguard.app.ui.components.ConfirmDialogHost
import com.credguard.app.ui.theme.CredGuardTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PolicySafetyTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun allowConfirmationNamesTheUidAndUsesItsActualScope() {
        var request by mutableStateOf(
            ConfirmRequest.AllowUid(10182, "Terminal", "org.example.term", 1),
        )
        var approved: Int? = null
        compose.setContent {
            CredGuardTheme {
                ConfirmDialogHost(
                    request, emptyMap(), onConfirm = { approved = request.uid },
                    onDismiss = {}, onExportFirst = {}, onDiscardAndExit = {},
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.rd_dialog_allow_body, 1))
            .performScrollTo().assertIsDisplayed()
        compose.runOnIdle { request = request.copy(uid = 110182) }
        compose.onNodeWithText(context.getString(R.string.refine_allow_profile, 1))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.rd_action_allow_app, "UID 110182"))
            .assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(110182, approved) }
    }

    @Test fun pendingUidRequiresAnExplicitAddAndCannotBeAddedTwice() {
        var items by mutableStateOf(listOf("10182"))
        compose.setContent {
            CredGuardTheme {
                ChipListEditor(
                    title = "", items = items, placeholder = "UID", numericOnly = true,
                    onAdd = { items = items + it }, onRemove = { items = items - it },
                )
            }
        }
        val field = compose.onNode(hasSetTextAction())
        val add = compose.onNodeWithContentDescription("${context.getString(R.string.action_add)} UID")
        field.performTextReplacement("10182")
        add.assertIsNotEnabled()
        field.performTextReplacement("110182")
        compose.onNodeWithText(context.getString(R.string.refine_pending_item)).assertIsDisplayed()
        add.assertIsEnabled()
        compose.runOnIdle { assertEquals(listOf("10182"), items) }
        field.performImeAction()
        compose.runOnIdle { assertEquals(listOf("10182", "110182"), items) }
        add.assertIsNotEnabled()
    }

    @Test fun allChangedFilesAreAvailableBeforeAcceptingANewBaseline() {
        val paths = (1..8).map { "/system/bin/example$it" }
        compose.setContent {
            CredGuardTheme {
                ConfirmDialogHost(
                    ConfirmRequest.ResetBaseline(paths), emptyMap(),
                    onConfirm = {}, onDismiss = {}, onExportFirst = {}, onDiscardAndExit = {},
                )
            }
        }
        compose.onNodeWithText(paths.last()).performScrollTo().assertIsDisplayed()
    }
}
