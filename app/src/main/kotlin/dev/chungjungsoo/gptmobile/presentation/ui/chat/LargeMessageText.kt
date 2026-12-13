package dev.chungjungsoo.gptmobile.presentation.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chungjungsoo.gptmobile.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Long messages stay collapsed, then scroll a window of short chunks.
 * One Text of the whole body would be measured with unbounded height inside the chat list.
 */
@Composable
internal fun LargeMessageText(
    text: String,
    isStreaming: Boolean,
    modifier: Modifier = Modifier,
    contentIdentity: Any = text
) {
    var expanded by rememberSaveable(contentIdentity) { mutableStateOf(false) }
    LaunchedEffect(text, isStreaming) {
        if (isStreaming) delay(200)
        ChatMarkdownCache.parse(text)
    }
    Column(modifier = modifier) {
        if (!expanded) {
            val preview = remember(text, isStreaming) {
                if (isStreaming) text.takeLast(MESSAGE_PREVIEW_CHARS) else text.take(MESSAGE_PREVIEW_CHARS)
            }
            Text(
                text = preview,
                maxLines = 8,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge
            )
            TextButton(onClick = { expanded = true }) {
                Text(stringResource(R.string.show_more))
            }
        } else {
            ChunkedPlainText(
                text = text,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp)
            )
            TextButton(onClick = { expanded = false }) {
                Text(stringResource(R.string.show_less))
            }
        }
    }
}

/**
 * Select-text sheet. A single Text inside verticalScroll is unbounded and crashes past the constraint limit.
 */
@Composable
internal fun SelectableMessageText(
    text: String,
    modifier: Modifier = Modifier
) {
    if (fitsDirectTextField(text)) {
        SelectionContainer(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 200.dp, max = 480.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(text)
        }
    } else {
        ChunkedPlainText(
            text = text,
            modifier = modifier
                .fillMaxWidth()
                .height(480.dp),
            selectable = true
        )
    }
}

@Composable
private fun ChunkedPlainText(
    text: String,
    modifier: Modifier,
    selectable: Boolean = false
) {
    val ends by produceState(initialValue = IntArray(0), text) {
        value = withContext(Dispatchers.Default) { chunkEndOffsets(text) }
    }
    if (ends.isEmpty()) {
        Text(
            text = text.take(MESSAGE_PREVIEW_CHARS),
            maxLines = 8,
            overflow = TextOverflow.Ellipsis
        )
        return
    }
    LazyColumn(modifier = modifier) {
        items(count = ends.size, key = { it }) { index ->
            val start = if (index == 0) 0 else ends[index - 1]
            val chunk = text.substring(start, ends[index])
            if (selectable) {
                SelectionContainer {
                    Text(chunk)
                }
            } else {
                Text(chunk)
            }
        }
    }
}
