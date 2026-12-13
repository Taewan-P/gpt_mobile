package dev.chungjungsoo.gptmobile.presentation.ui.chat

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.SavedStateHandle
import dev.chungjungsoo.gptmobile.data.agent.AgentRunCoordinator
import dev.chungjungsoo.gptmobile.data.context.CompactionResult
import dev.chungjungsoo.gptmobile.data.context.CompactionStatus
import dev.chungjungsoo.gptmobile.data.context.ModelContextSettings
import dev.chungjungsoo.gptmobile.data.database.entity.AgentRun
import dev.chungjungsoo.gptmobile.data.database.entity.AgentRunStatus
import dev.chungjungsoo.gptmobile.data.database.entity.AssistantRevision
import dev.chungjungsoo.gptmobile.data.database.entity.ChatRoomV2
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PersistAgentTurnRequest
import dev.chungjungsoo.gptmobile.data.database.entity.PersistAgentTurnResult
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.database.entity.ToolEvent
import dev.chungjungsoo.gptmobile.data.dto.ApiState
import dev.chungjungsoo.gptmobile.data.model.ChatAttachment
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.network.AnthropicAPI
import dev.chungjungsoo.gptmobile.data.network.GoogleAPI
import dev.chungjungsoo.gptmobile.data.network.OpenAIAPI
import dev.chungjungsoo.gptmobile.data.repository.AttachmentUploadCoordinator
import dev.chungjungsoo.gptmobile.data.repository.ChatRepository
import dev.chungjungsoo.gptmobile.data.repository.FakeLocalModelRepository
import dev.chungjungsoo.gptmobile.data.repository.FakeModelCatalogRepository
import dev.chungjungsoo.gptmobile.data.repository.SettingRepository
import dev.chungjungsoo.gptmobile.data.repository.ToolConnectionRepository
import dev.chungjungsoo.gptmobile.presentation.ui.setting.FakeSecretVault
import dev.chungjungsoo.gptmobile.presentation.ui.setting.FakeToolConnectionDao
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Drives the real ChatViewModel and AgentRunCoordinator on a dedicated main thread, against
 * repositories whose flows behave like Room (conflated snapshots emitted after each write).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelSendTest {
    private val mainExecutor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "test-main").apply { isDaemon = true } }
    private val mainDispatcher = mainExecutor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private lateinit var coordinator: AgentRunCoordinator

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
        mainExecutor.shutdownNow()
    }

    @Test
    fun `stop before the turn is saved puts the draft back and returns to idle at once`() = runBlocking {
        val repo = FakeChatRepository()
        val validationEntered = CompletableDeferred<Unit>()
        val validationGate = CompletableDeferred<Unit>()
        repo.validate = { _, _ ->
            validationEntered.complete(Unit)
            validationGate.await()
            null
        }
        val vm = readyViewModel(repo)

        send(vm, "hello")
        withTimeout(3_000) { validationEntered.await() }
        val right = onMain {
            vm.cancelActiveRuns()
            observe(vm)
        }
        assertEquals("hello", right.composer)
        assertTrue("stop must restore the screen without waiting", right.isIdle)
        // groupedMessages is derived with stateIn, so it reflects the rollback one dispatch later,
        // while validation is still blocked.
        settle()
        val rolledBack = onMain { observe(vm) }
        assertEquals(listOf("earlier"), rolledBack.userContents)

        validationGate.complete(Unit)
        delay(300)
        settle()
        assertEquals(rolledBack, onMain { observe(vm) })
        assertTrue(repo.persistCalls.isEmpty())
    }

    @Test
    fun `stop while the turn is being saved keeps it but never starts a reply`() = runBlocking {
        val repo = FakeChatRepository()
        val persistEntered = CompletableDeferred<Unit>()
        val persistGate = CompletableDeferred<Unit>()
        repo.persist = { request ->
            persistEntered.complete(Unit)
            persistGate.await()
            repo.defaultPersist(request)
        }
        val vm = readyViewModel(repo)

        send(vm, "hello")
        withTimeout(3_000) { persistEntered.await() }
        onMain { vm.cancelActiveRuns() }
        persistGate.complete(Unit)
        awaitIdle(vm)
        settle()

        assertTrue("no reply may start after stop", repo.markRunningCalls.isEmpty())
        assertEquals(listOf(AgentRunStatus.CANCELED), repo.newRuns().map { it.status })
        val state = onMain { observe(vm) }
        assertEquals(listOf("earlier", "hello"), state.userContents)
        assertEquals("", state.composer)
    }

    @Test
    fun `stop after the database reports the turn but before the insert returns still cancels`() = runBlocking {
        val repo = FakeChatRepository()
        val committed = CompletableDeferred<Unit>()
        val returnGate = CompletableDeferred<Unit>()
        repo.persist = { request ->
            val result = repo.defaultPersist(request)
            committed.complete(Unit)
            returnGate.await()
            result
        }
        val vm = readyViewModel(repo)

        send(vm, "hello")
        withTimeout(3_000) { committed.await() }
        settle()
        onMain { vm.cancelActiveRuns() }
        returnGate.complete(Unit)
        awaitIdle(vm)

        assertTrue("no reply may start after stop", repo.markRunningCalls.isEmpty())
        assertEquals(listOf(AgentRunStatus.CANCELED), repo.newRuns().map { it.status })
    }

    @Test
    fun `stop right after start, before the coordinator registers the run, still prevents the reply`() = runBlocking {
        val repo = FakeChatRepository()
        val vm = readyViewModel(repo)
        val gateHeld = CompletableDeferred<Unit>()
        val releaseGate = CompletableDeferred<Unit>()
        // While the chat gate is held, start() has returned but the run is not registered yet.
        val holder = CoroutineScope(Dispatchers.IO).launch {
            coordinator.withChatGate(CHAT_ID) {
                gateHeld.complete(Unit)
                releaseGate.await()
            }
        }
        withTimeout(3_000) { gateHeld.await() }

        send(vm, "hello")
        eventually { repo.newRuns().isNotEmpty() && !onMain { vm.isContextBusy.value } }
        settle()
        onMain { vm.cancelActiveRuns() }
        releaseGate.complete(Unit)
        delay(500)
        awaitIdle(vm)
        holder.cancel()

        assertTrue("no reply may start after stop", repo.markRunningCalls.isEmpty())
        assertEquals(listOf(AgentRunStatus.CANCELED), repo.newRuns().map { it.status })
    }

    @Test
    fun `a stop whose cancel cannot be saved says so and the next stop retries it`() = runBlocking {
        val repo = FakeChatRepository()
        val persistEntered = CompletableDeferred<Unit>()
        val persistGate = CompletableDeferred<Unit>()
        repo.persist = { request ->
            persistEntered.complete(Unit)
            persistGate.await()
            repo.defaultPersist(request)
        }
        repo.failQueuedWritesOnce = true
        val vm = readyViewModel(repo)
        val notices = collectNotices(vm)

        send(vm, "hello")
        withTimeout(3_000) { persistEntered.await() }
        onMain { vm.cancelActiveRuns() }
        persistGate.complete(Unit)
        eventually { notices.isNotEmpty() }
        assertEquals(listOf(AgentRunStatus.QUEUED), repo.newRuns().map { it.status })

        onMain { vm.cancelActiveRuns() }
        eventually { repo.newRuns().all { it.status == AgentRunStatus.CANCELED } }
        awaitIdle(vm)

        assertTrue(repo.markRunningCalls.isEmpty())
        assertEquals(listOf("Could not save this reply."), notices)
    }

    @Test
    fun `a reply that ends before the screen sees it still leaves the screen idle`() = runBlocking {
        val repo = FakeChatRepository()
        repo.reply = { flowOf(ApiState.Error("network unreachable"), ApiState.Done) }
        // Room and StateFlow hand collectors the latest snapshot only. Here the first snapshot the
        // screen gets already shows the run as FAILED, and the main thread is busy while it runs.
        repo.publishRunsOnlyWhenFinished = true
        repo.onPersisted = { mainExecutor.execute { Thread.sleep(400) } }
        repo.onRunStart = { mainExecutor.execute { Thread.sleep(400) } }
        val vm = readyViewModel(repo)

        send(vm, "hello")
        eventually { repo.newRuns().any { it.status == AgentRunStatus.FAILED } }
        settle()
        repo.runs.update { it + unrelatedRun() }
        settle()

        assertTrue("screen must be idle once the only run FAILED", onMain { observe(vm) }.isIdle)
    }

    @Test
    fun `a saved turn is started even if the database reports it first`() = runBlocking {
        val repo = FakeChatRepository()
        repo.persist = { request ->
            val result = repo.defaultPersist(request)
            // Room has committed and notified observers before this call returns.
            delay(400)
            result
        }
        val vm = readyViewModel(repo)

        send(vm, "hello")
        eventually(6_000) { repo.markRunningCalls.isNotEmpty() }
        awaitIdle(vm)
    }

    @Test
    fun `a failing thinking effort save after the insert does not strand the turn`() = runBlocking {
        val repo = FakeChatRepository()
        val persistEntered = CompletableDeferred<Unit>()
        val persistGate = CompletableDeferred<Unit>()
        repo.persist = { request ->
            persistEntered.complete(Unit)
            persistGate.await()
            repo.defaultPersist(request)
        }
        repo.failEffortSavesAfter = 1
        val vm = readyViewModel(repo)

        send(vm, "hello")
        withTimeout(3_000) { persistEntered.await() }
        onMain { vm.updateThinkingEffort("high") }
        delay(100)
        persistGate.complete(Unit)

        eventually { repo.markRunningCalls.isNotEmpty() }
        awaitIdle(vm)
    }

    @Test
    fun `an unexpected failure after the insert finishes its runs as failed and explains it`() = runBlocking {
        val repo = FakeChatRepository(profiles = listOf(PROFILE, SECOND_PROFILE))
        // The repository saves only the first run, so starting the second one fails after the insert.
        repo.persist = { request -> repo.defaultPersist(request.copy(runs = request.runs.take(1))) }
        val vm = readyViewModel(repo, FakeSettingRepository(listOf(PLATFORM, PLATFORM.copy(uid = SECOND_PROFILE, name = "Second"))))
        val notices = collectNotices(vm)

        send(vm, "hello")
        eventually { repo.newRuns().any { it.status == AgentRunStatus.FAILED } }
        awaitIdle(vm)

        assertTrue(repo.markRunningCalls.isEmpty())
        assertEquals(1, notices.size)
    }

    @Test
    fun `revision changes while a send is pending do not write the unsaved turn`() = runBlocking {
        val repo = FakeChatRepository(earlierRevisions = true)
        val validationEntered = CompletableDeferred<Unit>()
        val validationGate = CompletableDeferred<Unit>()
        repo.validate = { _, _ ->
            validationEntered.complete(Unit)
            validationGate.await()
            CompactionResult(CompactionStatus.INPUT_TOO_LARGE, "too big")
        }
        val vm = readyViewModel(repo)

        send(vm, "hello")
        withTimeout(3_000) { validationEntered.await() }
        onMain { vm.showPreviousAssistantRevision(0, 0) }
        delay(300)
        validationGate.complete(Unit)
        awaitIdle(vm)
        settle()

        assertTrue(
            "snapshot saved while a send was pending: ${repo.savedSnapshots.map { rows -> rows.map { it.id to it.content } }}",
            repo.savedSnapshots.isEmpty()
        )
    }

    @Test
    fun `text typed while a send was pending is kept when the send rolls back`() = runBlocking {
        val repo = FakeChatRepository()
        val validationEntered = CompletableDeferred<Unit>()
        val validationGate = CompletableDeferred<Unit>()
        repo.validate = { _, _ ->
            validationEntered.complete(Unit)
            validationGate.await()
            CompactionResult(CompactionStatus.INPUT_TOO_LARGE, "too big")
        }
        val vm = readyViewModel(repo)

        send(vm, "first")
        withTimeout(3_000) { validationEntered.await() }
        onMain { vm.question.setTextAndPlaceCursorAtEnd("second draft") }
        validationGate.complete(Unit)
        awaitIdle(vm)

        assertEquals("first\n\nsecond draft", onMain { vm.question.text.toString() })
    }

    @Test
    fun `attachments added while a send was pending are kept when the send rolls back`() = runBlocking {
        val repo = FakeChatRepository()
        val validationEntered = CompletableDeferred<Unit>()
        val validationGate = CompletableDeferred<Unit>()
        repo.validate = { _, _ ->
            validationEntered.complete(Unit)
            validationGate.await()
            CompactionResult(CompactionStatus.INPUT_TOO_LARGE, "too big")
        }
        val vm = readyViewModel(repo)
        val sent = readyAttachment("/tmp/sent.png")
        val added = readyAttachment("/tmp/added.png")

        onMain {
            vm.setDraftAttachments(listOf(sent))
            vm.question.setTextAndPlaceCursorAtEnd("hello")
            vm.askQuestion()
        }
        withTimeout(3_000) { validationEntered.await() }
        onMain { vm.setDraftAttachments(listOf(added)) }
        validationGate.complete(Unit)
        awaitIdle(vm)

        assertEquals(listOf(sent, added), vm.selectedAttachments.value)
    }

    @Test
    fun `first message of a new chat runs with its saved rows and chat id`() = runBlocking {
        val repo = FakeChatRepository(existingChat = false)
        val vm = readyViewModel(repo, chatRoomId = 0)

        send(vm, "first line\nsecond line")
        eventually { repo.replyRequests.isNotEmpty() }
        awaitIdle(vm)

        val context = repo.replyRequests.single()
        assertEquals(CHAT_ID, context.first().chatId)
        assertTrue("user message should carry its saved id", context.first().id > 0)
        assertEquals("first line second line", repo.persistCalls.single().chatRoom.title)
        assertEquals(listOf("first line\nsecond line"), onMain { observe(vm) }.userContents)
    }

    @Test
    fun `edit and resend uses the profile saved in settings`() = runBlocking {
        val repo = FakeChatRepository()
        val settings = FakeSettingRepository(listOf(PLATFORM.copy(token = "old-key")))
        val vm = readyViewModel(repo, settings)
        val resumeFetch = CompletableDeferred<Unit>()
        settings.platforms = listOf(PLATFORM.copy(token = "new-key"))
        // The resume refresh is still on its way when the edit is saved.
        settings.fetchGate = { call -> if (call == 2) resumeFetch.await() }
        onMain { vm.refreshLocalNetworkRequirement() }
        delay(100)

        val earlier = repo.messages.value.first { it.id == 1 }
        onMain { vm.saveUserMessageEdit(earlier.copy(content = "earlier, edited"), emptyList()) }
        eventually { repo.replyPlatforms.isNotEmpty() }
        resumeFetch.complete(Unit)

        assertEquals("new-key", repo.replyPlatforms.single().token)
    }

    @Test
    fun `stop while attachments are still preparing keeps the queued question`() = runBlocking {
        val repo = FakeChatRepository()
        val vm = readyViewModel(repo)
        val preparing = ChatAttachmentDraft(sourceFilePath = "/tmp/preparing.png")

        onMain {
            vm.setDraftAttachments(listOf(preparing))
            vm.question.setTextAndPlaceCursorAtEnd("hello")
            vm.askQuestion()
        }
        assertEquals("", onMain { vm.question.text.toString() })
        onMain { vm.cancelActiveRuns() }

        val state = onMain { observe(vm) }
        assertEquals("hello", state.composer)
        assertTrue(state.isIdle)
        onMain { vm.removeSelectedFile(preparing.sourceFilePath) }
        settle()
        assertTrue(repo.persistCalls.isEmpty())
    }

    @Test
    fun `oversized draft rolls back bubble, text, and attachment with one notice`() = runBlocking {
        val repo = FakeChatRepository()
        repo.validate = { _, _ -> CompactionResult(CompactionStatus.INPUT_TOO_LARGE, "too big") }
        val vm = readyViewModel(repo)
        val notices = collectNotices(vm)
        val photo = readyAttachment("/tmp/photo.png")

        onMain {
            vm.setDraftAttachments(listOf(photo))
            vm.question.setTextAndPlaceCursorAtEnd("hello")
            vm.askQuestion()
        }
        awaitIdle(vm)
        settle()

        val state = onMain { observe(vm) }
        assertEquals("hello", state.composer)
        assertEquals(listOf("earlier"), state.userContents)
        assertEquals(listOf(photo), vm.selectedAttachments.value)
        assertEquals(listOf("too big"), notices)
        assertTrue(repo.persistCalls.isEmpty())
        assertTrue("validation ran on the main thread", repo.threadsOf("validateDraftCapacity").none { it.startsWith("test-main") })
    }

    @Test
    fun `save failure rolls back and shows the database message`() = runBlocking {
        val repo = FakeChatRepository()
        repo.persist = { error("database is locked") }
        val vm = readyViewModel(repo)

        send(vm, "hello")
        awaitIdle(vm)

        val state = onMain { observe(vm) }
        assertEquals("hello", state.composer)
        assertEquals(listOf("earlier"), state.userContents)
        assertEquals("database is locked", vm.attachmentNotice.value)
        assertTrue("insert ran on the main thread", repo.threadsOf("persistAgentTurn").none { it.startsWith("test-main") })
    }

    @Test
    fun `platform decrypt failure on the send refetch rolls back`() = runBlocking {
        val repo = FakeChatRepository()
        val settings = FakeSettingRepository(listOf(PLATFORM.copy(token = null, secretRef = "profile_ref")))
        val vm = readyViewModel(repo, settings)
        settings.fetchFailure = IllegalStateException("Keystore decrypt failed")

        send(vm, "hello")
        awaitIdle(vm)

        val state = onMain { observe(vm) }
        assertEquals("hello", state.composer)
        assertEquals(listOf("earlier"), state.userContents)
        assertEquals("Keystore decrypt failed", vm.attachmentNotice.value)
        assertTrue("send refetch ran on the main thread", settings.fetchThreads.drop(1).none { it.startsWith("test-main") })
    }

    @Test
    fun `needs capacity opens the dialog, and saving it resends the restored draft`() = runBlocking {
        val repo = FakeChatRepository()
        var needsCapacity = true
        repo.validate = { _, _ -> if (needsCapacity) CompactionResult(CompactionStatus.NEEDS_CAPACITY, "") else null }
        val vm = readyViewModel(repo)

        send(vm, "hello")
        eventually { onMain { observe(vm) }.isIdle && vm.chatContextState.value != null }
        assertEquals("hello", onMain { vm.question.text.toString() })

        needsCapacity = false
        onMain { vm.saveChatContextSettings(32_000, resumableReplies = false, compactNow = false) }
        eventually { repo.persistCalls.isNotEmpty() }
        awaitIdle(vm)
        assertEquals(listOf("hello"), repo.persistCalls.map { it.userMessage.content })
        assertEquals("", onMain { vm.question.text.toString() })
    }

    @Test
    fun `double tap sends once`() = runBlocking {
        val repo = FakeChatRepository()
        val vm = readyViewModel(repo)

        onMain {
            vm.question.setTextAndPlaceCursorAtEnd("hello")
            vm.askQuestion()
            vm.askQuestion()
        }
        eventually { onMain { observe(vm) }.isIdle && repo.markRunningCalls.isNotEmpty() }
        settle()

        assertEquals(1, repo.persistCalls.size)
    }

    @Test
    fun `consecutive turns each end idle with their reply`() = runBlocking {
        val repo = FakeChatRepository()
        val vm = readyViewModel(repo)

        listOf("one", "two", "three").forEach { text ->
            send(vm, text)
            eventually { repo.replyRequests.any { it.last().content == text } }
            awaitIdle(vm)
        }
        settle()

        assertEquals(listOf("earlier", "one", "two", "three"), onMain { observe(vm) }.userContents)
        assertEquals(listOf("Reply to one", "Reply to two", "Reply to three"), repo.newAssistantContents())
    }

    private data class Observed(
        val composer: String,
        val userContents: List<String>,
        val loading: List<ChatViewModel.LoadingState>,
        val busy: Boolean
    ) {
        val isIdle: Boolean get() = loading.all { it == ChatViewModel.LoadingState.Idle } && !busy
    }

    private fun observe(vm: ChatViewModel) = Observed(
        composer = vm.question.text.toString(),
        userContents = vm.groupedMessages.value.userMessages.map { it.content },
        loading = vm.loadingStates.value,
        busy = vm.isContextBusy.value
    )

    private suspend fun send(vm: ChatViewModel, text: String) = onMain {
        vm.question.setTextAndPlaceCursorAtEnd(text)
        vm.askQuestion()
    }

    private suspend fun collectNotices(vm: ChatViewModel): MutableList<String> {
        val notices = CopyOnWriteArrayList<String>()
        scope.launch {
            vm.attachmentNotice.collect { notice ->
                if (notice != null) {
                    notices += notice
                    vm.consumeAttachmentNotice()
                }
            }
        }
        settle()
        return notices
    }

    private suspend fun <T> onMain(block: () -> T): T = withContext(mainDispatcher) { block() }

    // groupedMessages is derived with stateIn, so it catches up one main-thread dispatch later.
    private suspend fun awaitIdle(vm: ChatViewModel) {
        eventually { onMain { observe(vm) }.isIdle }
        settle()
    }

    private suspend fun settle() {
        repeat(6) {
            onMain { }
            delay(25)
        }
    }

    private suspend fun eventually(timeoutMs: Long = 4_000, condition: suspend () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(10)
        }
    }

    private suspend fun readyViewModel(
        repo: FakeChatRepository,
        settings: FakeSettingRepository = FakeSettingRepository(listOf(PLATFORM)),
        chatRoomId: Int = CHAT_ID
    ): ChatViewModel {
        val context = ServiceFriendlyContext()
        coordinator = AgentRunCoordinator(context, repo)
        val vm = onMain {
            ChatViewModel(
                savedStateHandle = SavedStateHandle(mapOf("chatRoomId" to chatRoomId, "enabledPlatforms" to repo.profiles.joinToString(","))),
                context = context,
                chatRepository = repo,
                settingRepository = settings,
                attachmentUploadCoordinator = AttachmentUploadCoordinator(unimplemented<OpenAIAPI>(), unimplemented<AnthropicAPI>(), unimplemented<GoogleAPI>()),
                agentRunCoordinator = coordinator,
                toolConnectionRepository = ToolConnectionRepository(FakeToolConnectionDao(), FakeSecretVault()) { _, _, _ -> "binding" },
                localModelRepository = FakeLocalModelRepository(),
                modelCatalogRepository = FakeModelCatalogRepository()
            )
        }
        eventually { vm.enabledPlatformsInApp.value.isNotEmpty() && vm.chatRoom.value.id == chatRoomId && (chatRoomId == 0 || vm.isLoaded.value) }
        settle()
        return vm
    }

    private fun readyAttachment(path: String) = ChatAttachmentDraft(
        sourceFilePath = path,
        preparedFilePath = path.replace(".png", "-prepared.png"),
        attachment = ChatAttachment(
            localFilePath = path,
            preparedFilePath = path.replace(".png", "-prepared.png"),
            displayName = path.substringAfterLast('/'),
            mimeType = "image/png",
            sizeBytes = 10
        ),
        mimeType = "image/png",
        status = ChatAttachmentDraft.Status.Ready
    )

    private fun unrelatedRun() = AgentRun(
        runId = "unrelated-${System.nanoTime()}",
        chatId = 999,
        userMessageId = 1,
        assistantMessageId = 2,
        profileUid = PROFILE,
        providerSnapshot = "CUSTOM",
        modelSnapshot = "m"
    )

    private class ServiceFriendlyContext : ContextWrapper(null) {
        override fun startService(service: Intent?): ComponentName? = null
        override fun startForegroundService(service: Intent?): ComponentName? = null
    }

    private class FakeSettingRepository(@Volatile var platforms: List<PlatformV2>) : SettingRepository by unimplemented<SettingRepository>() {
        val fetchThreads = CopyOnWriteArrayList<String>()
        private val calls = AtomicInteger()

        @Volatile
        var fetchFailure: Exception? = null

        @Volatile
        var fetchGate: suspend (call: Int) -> Unit = {}

        override suspend fun fetchPlatformV2s(): List<PlatformV2> {
            fetchThreads += Thread.currentThread().name
            fetchGate(calls.incrementAndGet())
            fetchFailure?.let { throw it }
            return platforms
        }

        override suspend fun getPlatformV2ById(id: Int): PlatformV2? = platforms.firstOrNull { it.id == id }
    }

    private class FakeChatRepository(
        existingChat: Boolean = true,
        earlierRevisions: Boolean = false,
        val profiles: List<String> = listOf(PROFILE)
    ) : ChatRepository by unimplemented<ChatRepository>() {
        private val room = ChatRoomV2(id = CHAT_ID, title = "t", enabledPlatform = profiles)
        val messages = MutableStateFlow(
            if (existingChat) {
                listOf(MessageV2(id = 1, chatId = CHAT_ID, content = "earlier", platformType = null, createdAt = 1)) +
                    profiles.mapIndexed { index, profile ->
                        MessageV2(
                            id = 2 + index,
                            chatId = CHAT_ID,
                            content = "answer",
                            linkedMessageId = 1,
                            platformType = profile,
                            currentRunId = "old-run-$index",
                            createdAt = 2,
                            revisions = if (earlierRevisions) listOf(AssistantRevision(content = "older answer", createdAt = 1)) else emptyList()
                        )
                    }
            } else {
                emptyList()
            }
        )
        val runs = MutableStateFlow(
            if (existingChat) {
                profiles.mapIndexed { index, profile ->
                    AgentRun(
                        runId = "old-run-$index",
                        chatId = CHAT_ID,
                        userMessageId = 1,
                        assistantMessageId = 2 + index,
                        profileUid = profile,
                        providerSnapshot = "CUSTOM",
                        modelSnapshot = "m",
                        status = AgentRunStatus.COMPLETED
                    )
                }
            } else {
                emptyList()
            }
        )
        private var nextMessageId = 100
        private val effortSaves = AtomicInteger()
        private val threads = CopyOnWriteArrayList<Pair<String, String>>()
        val persistCalls = CopyOnWriteArrayList<PersistAgentTurnRequest>()
        val markRunningCalls = CopyOnWriteArrayList<String>()
        val savedSnapshots = CopyOnWriteArrayList<List<MessageV2>>()
        val replyRequests = CopyOnWriteArrayList<List<MessageV2>>()
        val replyPlatforms = CopyOnWriteArrayList<PlatformV2>()

        @Volatile
        var failEffortSavesAfter = Int.MAX_VALUE

        @Volatile
        var publishRunsOnlyWhenFinished = false

        @Volatile
        var failQueuedWritesOnce = false

        @Volatile
        var onRunStart: () -> Unit = {}

        @Volatile
        var onPersisted: () -> Unit = {}

        private val unpublishedRuns = CopyOnWriteArrayList<AgentRun>()

        @Volatile
        var validate: suspend (PlatformV2, MessageV2) -> CompactionResult? = { _, _ -> null }

        @Volatile
        var persist: suspend (PersistAgentTurnRequest) -> PersistAgentTurnResult = { defaultPersist(it) }

        @Volatile
        var reply: (List<MessageV2>) -> Flow<ApiState> = { userMessages ->
            flowOf(ApiState.Success("Reply to ${userMessages.last().content}"), ApiState.Done)
        }

        fun threadsOf(call: String) = threads.filter { it.first == call }.map { it.second }

        fun newRuns() = (runs.value + unpublishedRuns).filter { !it.runId.startsWith("old-run") && it.chatId == CHAT_ID }

        fun newAssistantContents() = messages.value.filter { it.platformType != null && it.id >= 100 }.map { it.content }

        @Synchronized
        fun defaultPersist(request: PersistAgentTurnRequest): PersistAgentTurnResult {
            val chatRoom = if (request.chatRoom.id == 0) request.chatRoom.copy(id = CHAT_ID) else request.chatRoom
            val user = request.userMessage.let { message ->
                if (message.id == 0) message.copy(id = nextMessageId++, chatId = chatRoom.id) else message.copy(chatId = chatRoom.id)
            }
            val assistants = request.runs.map { draft ->
                MessageV2(
                    id = nextMessageId++,
                    chatId = chatRoom.id,
                    content = "",
                    linkedMessageId = user.id,
                    platformType = draft.profileUid,
                    currentRunId = draft.runId,
                    createdAt = draft.createdAt
                )
            }
            val agentRuns = request.runs.zip(assistants) { draft, assistant ->
                AgentRun(
                    runId = draft.runId,
                    chatId = chatRoom.id,
                    userMessageId = user.id,
                    assistantMessageId = assistant.id,
                    profileUid = draft.profileUid,
                    providerSnapshot = draft.providerSnapshot,
                    modelSnapshot = draft.modelSnapshot,
                    createdAt = draft.createdAt
                )
            }
            messages.update { current -> current.filterNot { it.id == user.id } + user + assistants }
            if (publishRunsOnlyWhenFinished) unpublishedRuns += agentRuns else runs.update { it + agentRuns }
            return PersistAgentTurnResult(chatRoom, user, assistants, agentRuns)
        }

        private fun record(call: String) {
            threads += call to Thread.currentThread().name
        }

        @Synchronized
        private fun setStatus(runId: String, status: String, allowed: Set<String>): Boolean {
            unpublishedRuns.firstOrNull { it.runId == runId }?.let { hidden ->
                if (hidden.status !in allowed) return false
                unpublishedRuns.remove(hidden)
                val updated = hidden.copy(status = status)
                if (status == AgentRunStatus.QUEUED || status == AgentRunStatus.RUNNING) unpublishedRuns += updated else runs.update { it + updated }
                return true
            }
            var changed = false
            runs.update { list ->
                list.map { run ->
                    if (run.runId == runId && run.status in allowed) {
                        changed = true
                        run.copy(status = status)
                    } else {
                        run
                    }
                }
            }
            return changed
        }

        override fun observeMessagesV2(chatId: Int): Flow<List<MessageV2>> = messages.map { list -> list.filter { it.chatId == chatId } }
        override fun observeAgentRuns(chatId: Int): Flow<List<AgentRun>> = runs.map { list -> list.filter { it.chatId == chatId } }
        override fun observeToolEvents(chatId: Int): Flow<List<ToolEvent>> = flowOf(emptyList())
        override suspend fun fetchChatListV2(): List<ChatRoomV2> = listOf(room)
        override suspend fun fetchMessagesV2(chatId: Int): List<MessageV2> = messages.value.filter { it.chatId == chatId }
        override suspend fun fetchChatPlatformModels(chatId: Int): Map<String, String> = emptyMap()
        override suspend fun saveChatPlatformModels(chatId: Int, models: Map<String, String>) = Unit

        override suspend fun updateChatThinkingEffort(chatId: Int, thinkingEffort: String?) {
            check(effortSaves.incrementAndGet() <= failEffortSavesAfter) { "disk full" }
        }

        override suspend fun validateDraftCapacity(platform: PlatformV2, message: MessageV2): CompactionResult? {
            record("validateDraftCapacity")
            return validate(platform, message)
        }

        override suspend fun getModelContextSettings(platform: PlatformV2): ModelContextSettings = ModelContextSettings(
            platformUid = platform.uid,
            model = platform.model,
            endpoint = platform.apiUrl,
            overrideContextWindowTokens = null,
            detectedContextWindowTokens = null,
            resumableReplies = false,
            supportsResumableReplies = false,
            canCompact = true
        )

        override suspend fun saveModelContextSettings(platform: PlatformV2, contextWindowTokens: Int?, resumableReplies: Boolean) = Unit

        override suspend fun persistAgentTurn(request: PersistAgentTurnRequest): PersistAgentTurnResult {
            record("persistAgentTurn")
            persistCalls += request
            return persist(request).also { onPersisted() }
        }

        override suspend fun markAgentRunRunning(runId: String, startedAt: Long): Boolean {
            markRunningCalls += runId
            onRunStart()
            return setStatus(runId, AgentRunStatus.RUNNING, setOf(AgentRunStatus.QUEUED))
        }

        override suspend fun completeChat(
            userMessages: List<MessageV2>,
            assistantMessages: List<List<MessageV2>>,
            platform: PlatformV2,
            runId: String
        ): Flow<ApiState> {
            replyRequests += userMessages
            replyPlatforms += platform
            return reply(userMessages)
        }

        override suspend fun finishAgentRun(runId: String, status: String, completedAt: Long, terminalError: String?): Boolean = setStatus(runId, status, setOf(AgentRunStatus.RUNNING))

        override suspend fun finishQueuedAgentRun(runId: String, status: String, completedAt: Long, terminalError: String?): Boolean {
            if (failQueuedWritesOnce) {
                failQueuedWritesOnce = false
                error("disk I/O error")
            }
            return setStatus(runId, status, setOf(AgentRunStatus.QUEUED))
        }

        override suspend fun finishActiveAgentRun(runId: String, status: String, completedAt: Long, terminalError: String?): Boolean = setStatus(runId, status, setOf(AgentRunStatus.QUEUED, AgentRunStatus.RUNNING))

        override suspend fun updateAgentMessage(message: MessageV2) {
            messages.update { list -> list.map { if (it.id == message.id) message else it } }
        }

        override suspend fun saveChat(chatRoom: ChatRoomV2, messages: List<MessageV2>, chatPlatformModels: Map<String, String>): ChatRoomV2 {
            savedSnapshots += messages
            return chatRoom
        }
    }

    private companion object {
        const val CHAT_ID = 5
        const val PROFILE = "profile"
        const val SECOND_PROFILE = "profile-2"
        val PLATFORM = PlatformV2(
            uid = PROFILE,
            name = "Mock",
            compatibleType = ClientType.CUSTOM,
            enabled = true,
            apiUrl = "https://api.example.com/v1",
            token = "k",
            model = "m"
        )
    }
}

private inline fun <reified T : Any> unimplemented(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java)
) { proxy, method, args ->
    when (method.name) {
        "toString" -> "Unimplemented<${T::class.java.simpleName}>"
        "hashCode" -> System.identityHashCode(proxy)
        "equals" -> proxy === args?.firstOrNull()
        else -> throw UnsupportedOperationException("not faked: ${T::class.java.simpleName}.${method.name}")
    }
} as T

private fun ChatViewModel.privateField(name: String): Any? = ChatViewModel::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this)

@Suppress("UNCHECKED_CAST")
private fun ChatViewModel.setDraftAttachments(attachments: List<ChatAttachmentDraft>) {
    (privateField("_selectedAttachments") as MutableStateFlow<List<ChatAttachmentDraft>>).value = attachments
}
