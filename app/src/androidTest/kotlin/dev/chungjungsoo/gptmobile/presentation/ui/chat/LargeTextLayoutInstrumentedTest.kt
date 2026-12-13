package dev.chungjungsoo.gptmobile.presentation.ui.chat

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.presentation.theme.GPTMobileTheme
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.Timeout

/**
 * Times paste, edit, bubble, edit-dialog, and select-sheet layout for drafts that used to
 * exceed Compose's constraint limit. Results are logged as `LargeTextBench`.
 */
class LargeTextLayoutInstrumentedTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(Timeout(120, TimeUnit.SECONDS))
        .around(composeRule)

    @Test
    fun composer_50kbParagraphs_becomesIdle() {
        benchComposer(50_000)
    }

    @Test
    fun composer_200kbParagraphs_becomesIdle() {
        benchComposer(200_000)
    }

    @Test
    fun composer_1mbParagraphs_becomesIdle() {
        benchComposer(1_000_000)
    }

    @Test
    fun composer_eightThousandNewlines_becomesIdle() {
        benchComposer(text = "x\n".repeat(8_000), label = "composer-8000-newlines")
    }

    @Test
    fun userBubble_200kbInsideLazyColumn_becomesIdle() {
        val text = paragraphText(200_000)
        bench("bubble-200kb") {
            composeRule.setContent {
                GPTMobileTheme {
                    LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            UserChatBubble(text = text)
                        }
                    }
                }
            }
        }
        composeRule.onNodeWithText("Show more").assertExists()
        shoot("bubble-show-more")
    }

    @Test
    fun editDialog_200kb_becomesIdle() {
        val text = paragraphText(200_000)
        bench("edit-dialog-200kb") {
            composeRule.setContent {
                GPTMobileTheme {
                    UserMessageEditDialog(
                        initialQuestion = MessageV2(content = text, platformType = null),
                        attachments = emptyList(),
                        onFileSelected = {},
                        onCopyFailed = {},
                        onFileRemoved = {},
                        onDismissRequest = {},
                        onConfirmRequest = {}
                    )
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithTag(LARGE_DRAFT_EDITOR_TAG, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(LARGE_DRAFT_EDITOR_TAG, useUnmergedTree = true).assertExists()
    }

    @Test
    fun selectSheetPattern_200kb_becomesIdle() {
        val text = paragraphText(200_000)
        bench("select-sheet-200kb") {
            composeRule.setContent {
                GPTMobileTheme {
                    SelectableMessageText(text = text)
                }
            }
        }
        composeRule.onNodeWithText("Lorem ipsum", substring = true).assertExists()
    }

    private fun benchComposer(chars: Int) {
        benchComposer(paragraphText(chars), "composer-$chars")
    }

    private fun benchComposer(text: String, label: String) {
        val state = TextFieldState()
        composeRule.setContent {
            GPTMobileTheme {
                ChatInputBox(inputState = state)
            }
        }
        bench(label) {
            composeRule.runOnIdle {
                state.setTextAndPlaceCursorAtEnd(text)
            }
        }
        val shownStart = SystemClock.elapsedRealtime()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithTag(LARGE_DRAFT_EDITOR_TAG, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        Log.i(TAG, "OK $label-shown ${SystemClock.elapsedRealtime() - shownStart}ms")
        composeRule.onNodeWithTag(LARGE_DRAFT_EDITOR_TAG, useUnmergedTree = true).assertExists()
        val editStart = SystemClock.elapsedRealtime()
        composeRule.waitUntil(timeoutMillis = 20_000) {
            composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        }
        Log.i(TAG, "OK $label-editable ${SystemClock.elapsedRealtime() - editStart}ms")
        composeRule.onNode(hasSetTextAction()).performTextInput("Q")
        composeRule.waitForIdle()
        Log.i(TAG, "OK $label-typeQ ${SystemClock.elapsedRealtime() - editStart}ms")
        check(state.text.contains("Q")) { "typed character missing after paste" }
        if (label == "composer-8000-newlines") shoot("composer-8000-newlines")
    }

    private fun bench(label: String, block: () -> Unit) {
        val start = SystemClock.elapsedRealtime()
        Log.i(TAG, "START $label")
        try {
            block()
            composeRule.waitForIdle()
            Log.i(TAG, "OK $label ${SystemClock.elapsedRealtime() - start}ms charsMeasured=idle")
        } catch (error: Throwable) {
            Log.e(
                TAG,
                "FAIL $label ${SystemClock.elapsedRealtime() - start}ms " +
                    "${error.javaClass.name}: ${error.message}"
            )
            throw error
        }
    }

    private fun shoot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val dir = instrumentation.targetContext.externalCacheDir ?: return
        val file = File(dir, "$name.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Log.i(TAG, "SHOT ${file.absolutePath}")
    }

    private companion object {
        const val TAG = "LargeTextBench"
    }
}

internal fun paragraphText(targetChars: Int): String {
    val line = "Lorem ipsum dolor sit amet, consectetur adipiscing elit. Sed do eiusmod tempor.\n"
    val builder = StringBuilder(targetChars + line.length)
    while (builder.length < targetChars) {
        builder.append(line)
    }
    return builder.substring(0, targetChars)
}
