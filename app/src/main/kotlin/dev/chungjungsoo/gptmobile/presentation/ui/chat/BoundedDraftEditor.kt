package dev.chungjungsoo.gptmobile.presentation.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chungjungsoo.gptmobile.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext

internal const val LARGE_DRAFT_EDITOR_TAG = "large-draft-editor"

private const val CHUNKED_DRAFT = -1
private const val EXTERNAL_DRAFT_EDIT = -2

/**
 * Sends the chunked document back into [TextFieldState] without laying it out.
 * The composer calls this on send so the view model still reads [TextFieldState].
 */
internal class DraftFlushHandle {
    internal var currentText: (() -> String)? = null

    fun flush(state: TextFieldState) {
        val text = currentText?.invoke() ?: return
        state.edit {
            if (asCharSequence().toString() != text) {
                replace(0, length, text)
            }
        }
    }
}

/**
 * Small drafts use [BasicTextField] capped with [heightIn] and its own line limit.
 * Larger drafts never enter that field: they scroll as short chunks so measure stays
 * inside Compose's constraint limit and keystrokes do not relayout the whole draft.
 */
@Composable
internal fun BoundedDraftEditor(
    state: TextFieldState,
    enabled: Boolean,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    cursorBrush: Brush = SolidColor(MaterialTheme.colorScheme.primary),
    maxHeight: Dp = 160.dp,
    placeholder: @Composable () -> Unit = {},
    flushHandle: DraftFlushHandle? = null,
    onHasTextChange: (Boolean) -> Unit = {},
    onUserEdit: () -> Unit = {}
) {
    val overflow = remember { Channel<String>(Channel.CONFLATED) }
    // The visible field never holds an oversized draft. Programmatic edits of [state] would
    // otherwise lay the whole string out inside the composed field before recomposition.
    val local = remember { TextFieldState() }
    var document by remember(state) { mutableStateOf<DraftDocument?>(null) }
    var mirrored by remember(state) { mutableStateOf(true) }
    var focusedChunk by remember(state) { mutableIntStateOf(0) }
    var chunkGeneration by remember(state) { mutableIntStateOf(0) }
    var echoedLocal by remember { mutableStateOf<String?>(null) }
    var loadingCharacters by remember { mutableStateOf<Int?>(null) }
    val chunked = document
    val localHasText by remember { derivedStateOf { local.text.isNotEmpty() } }
    val hasText = if (chunked != null) chunked.length > 0 else localHasText
    val showPlaceholder by remember { derivedStateOf { local.text.isEmpty() } }

    SideEffect {
        flushHandle?.currentText = document?.let { doc -> { doc.snapshot() } }
    }
    LaunchedEffect(hasText) {
        onHasTextChange(hasText)
    }
    LaunchedEffect(state) {
        for (pasted in overflow) {
            val doc = withContext(Dispatchers.Default) { DraftDocument(pasted) }
            document = doc
            focusedChunk = 0
            chunkGeneration++
            mirrored = false
            withFrameNanos { }
            val text = doc.snapshot()
            state.edit { replace(0, length, text) }
            mirrored = true
        }
    }
    LaunchedEffect(local) {
        snapshotFlow { local.text.toString() }.collect { value ->
            if (value == echoedLocal) {
                echoedLocal = null
                return@collect
            }
            if (document != null || !fitsDirectTextField(value)) return@collect
            val backing = state.text
            // An oversized backing draft is loaded by the watcher below. Do not replace it with
            // the still-empty visible field.
            if (!fitsDirectTextField(backing) || backing.contentEquals(value)) return@collect
            state.edit { replace(0, length, value) }
            onUserEdit()
        }
    }
    LaunchedEffect(state) {
        snapshotFlow {
            val doc = document
            when {
                doc == null -> state.text.length
                // The editor's own edits keep both lengths equal. A mismatch means the view model
                // replaced the draft, for example clearing it after a send.
                mirrored && state.text.length != doc.length -> EXTERNAL_DRAFT_EDIT
                else -> CHUNKED_DRAFT
            }
        }.collect { observed ->
            if (observed == CHUNKED_DRAFT) return@collect
            if (observed == EXTERNAL_DRAFT_EDIT) {
                document = null
                focusedChunk = 0
                chunkGeneration++
            }
            if (document != null) return@collect
            val backingLength = state.text.length
            if (backingLength > DIRECT_FIELD_MAX_CHARS) {
                loadingCharacters = backingLength
                withFrameNanos { }
            }
            val backing = state.text.toString()
            if (!fitsDirectTextField(backing)) {
                loadingCharacters = backing.length
                val doc = withContext(Dispatchers.Default) { DraftDocument(backing) }
                if (document == null) {
                    document = doc
                    focusedChunk = 0
                    chunkGeneration++
                    mirrored = true
                }
                loadingCharacters = null
            } else if (local.text.toString() != backing) {
                loadingCharacters = null
                echoedLocal = backing
                local.edit { replace(0, length, backing) }
            }
        }
    }

    val pendingCharacters = loadingCharacters
    if (pendingCharacters != null && chunked == null) {
        Text(
            text = stringResource(R.string.large_text_editor, pendingCharacters),
            style = textStyle,
            modifier = modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .testTag(LARGE_DRAFT_EDITOR_TAG)
        )
    } else if (chunked == null) {
        BasicTextField(
            state = local,
            modifier = modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight),
            enabled = enabled,
            textStyle = textStyle,
            cursorBrush = cursorBrush,
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5),
            inputTransformation = InputTransformation {
                if (!fitsDirectTextField(asCharSequence())) {
                    overflow.trySend(toString())
                    replace(0, length, "")
                }
            },
            decorator = { innerTextField ->
                Box(Modifier.fillMaxWidth()) {
                    if (showPlaceholder) placeholder()
                    innerTextField()
                }
            }
        )
    } else {
        val description = stringResource(R.string.large_text_editor, chunked.length)
        Column(
            modifier = modifier
                .fillMaxWidth()
                .height(maxHeight)
                .testTag(LARGE_DRAFT_EDITOR_TAG)
                .semantics { contentDescription = description }
        ) {
            Text(
                text = description,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = true)) {
                items(count = chunked.chunkCount, key = { it }) { index ->
                    if (index == focusedChunk) {
                        ChunkTextField(
                            seed = chunked.chunk(index),
                            seedToken = chunkGeneration to index,
                            enabled = enabled,
                            textStyle = textStyle,
                            cursorBrush = cursorBrush,
                            onOverflow = { proposed ->
                                val start = chunked.chunkStart(index)
                                val oldEnd = start + chunked.chunk(index).length
                                val next = chunked.replaceChunk(index, proposed)
                                if (mirrored) {
                                    state.edit {
                                        val safeEnd = oldEnd.coerceAtMost(length)
                                        val safeStart = start.coerceAtMost(safeEnd)
                                        replace(safeStart, safeEnd, proposed)
                                    }
                                }
                                onUserEdit()
                                if (chunked.length <= DIRECT_FIELD_MAX_CHARS && fitsDirectTextField(chunked.snapshot())) {
                                    val small = chunked.snapshot()
                                    document = null
                                    mirrored = true
                                    state.edit { replace(0, length, small) }
                                } else {
                                    focusedChunk = next.coerceIn(0, (chunked.chunkCount - 1).coerceAtLeast(0))
                                    chunkGeneration++
                                }
                            },
                            onValue = { proposed ->
                                if (!fitsTextChunk(proposed)) return@ChunkTextField
                                val start = chunked.chunkStart(index)
                                val oldEnd = start + chunked.chunk(index).length
                                if (proposed == chunked.chunk(index)) return@ChunkTextField
                                chunked.replaceChunk(index, proposed)
                                if (mirrored) {
                                    state.edit {
                                        val safeEnd = oldEnd.coerceAtMost(length)
                                        val safeStart = start.coerceAtMost(safeEnd)
                                        replace(safeStart, safeEnd, proposed)
                                    }
                                }
                                onUserEdit()
                                if (chunked.length <= DIRECT_FIELD_MAX_CHARS && fitsDirectTextField(chunked.snapshot())) {
                                    val small = chunked.snapshot()
                                    document = null
                                    mirrored = true
                                    state.edit { replace(0, length, small) }
                                }
                            }
                        )
                    } else {
                        Text(
                            text = chunked.chunk(index),
                            style = textStyle,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(enabled = enabled) { focusedChunk = index }
                                .padding(vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChunkTextField(
    seed: String,
    seedToken: Any,
    enabled: Boolean,
    textStyle: TextStyle,
    cursorBrush: Brush,
    onValue: (String) -> Unit,
    onOverflow: (String) -> Unit
) {
    val field = remember(seedToken) { TextFieldState(seed) }
    val overflow = remember { Channel<String>(Channel.CONFLATED) }
    LaunchedEffect(field) {
        var last = field.text.toString()
        snapshotFlow { field.text.toString() }.collect { value ->
            if (value == last) return@collect
            last = value
            onValue(value)
        }
    }
    LaunchedEffect(overflow) {
        for (proposed in overflow) {
            onOverflow(proposed)
        }
    }
    BasicTextField(
        state = field,
        enabled = enabled,
        textStyle = textStyle,
        cursorBrush = cursorBrush,
        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 96.dp)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.35f)),
        inputTransformation = InputTransformation {
            if (!fitsTextChunk(asCharSequence())) {
                overflow.trySend(toString())
                revertAllChanges()
            }
        }
    )
}
