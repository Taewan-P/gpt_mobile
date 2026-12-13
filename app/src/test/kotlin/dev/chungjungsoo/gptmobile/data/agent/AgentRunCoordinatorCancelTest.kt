package dev.chungjungsoo.gptmobile.data.agent

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import dev.chungjungsoo.gptmobile.data.database.entity.AgentRunStatus
import dev.chungjungsoo.gptmobile.data.database.entity.MessageV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.dto.ApiState
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.repository.ChatRepository
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRunCoordinatorCancelTest {
    @Test
    fun `a run cancelled before it is registered never reaches the provider`() = runBlocking {
        val repo = RecordingRunRepository()
        // Make the cancellation's database write wait until start() has registered the run and
        // marked it RUNNING: the interleaving where the cancel's job lookup found nothing.
        repo.holdCancelWriteUntilRunning = true
        val coordinator = AgentRunCoordinator(ServiceContext(), repo)

        // Holding the chat gate keeps start() from registering the run until the cancellation has
        // already looked for its job and found none.
        coordinator.withChatGate(7) {
            coordinator.cancelRuns(setOf(RUN_ID))
            coordinator.start(listOf(request()))
            delay(200)
        }
        delay(1_000)

        assertTrue("provider was called for a cancelled run", repo.providerCalls.isEmpty())
        assertEquals(AgentRunStatus.CANCELED, repo.statuses[RUN_ID])
    }

    @Test
    fun `finishing unstarted runs reports a status write that failed`() = runBlocking {
        val repo = RecordingRunRepository()
        repo.failQueuedWrites = true
        val coordinator = AgentRunCoordinator(ServiceContext(), repo)

        val written = coordinator.finishUnstartedRuns(listOf(RUN_ID to assistant()), AgentRunStatus.CANCELED, error = null)

        assertEquals(false, written)
        assertEquals(AgentRunStatus.QUEUED, repo.statuses[RUN_ID])
    }

    private fun request() = AgentRunRequest(
        runId = RUN_ID,
        chatId = 7,
        assistantMessage = assistant(),
        platform = PlatformV2(uid = "profile", name = "Mock", compatibleType = ClientType.CUSTOM, apiUrl = "https://api.example.com/v1", model = "m"),
        userMessages = listOf(MessageV2(id = 10, chatId = 7, content = "hello", platformType = null)),
        assistantMessages = listOf(listOf(assistant()))
    )

    private fun assistant() = MessageV2(id = 11, chatId = 7, content = "", platformType = "profile", currentRunId = RUN_ID)

    private class ServiceContext : ContextWrapper(null) {
        override fun startService(service: Intent?): ComponentName? = null
        override fun startForegroundService(service: Intent?): ComponentName? = null
    }

    private class RecordingRunRepository : ChatRepository by unimplemented() {
        val statuses = ConcurrentHashMap(mapOf(RUN_ID to AgentRunStatus.QUEUED))
        val providerCalls = CopyOnWriteArrayList<String>()
        private val running = CompletableDeferred<Unit>()

        @Volatile
        var holdCancelWriteUntilRunning = false

        @Volatile
        var failQueuedWrites = false

        private fun move(runId: String, to: String, from: Set<String>): Boolean {
            val current = statuses[runId] ?: return false
            if (current !in from) return false
            statuses[runId] = to
            return true
        }

        override suspend fun markAgentRunRunning(runId: String, startedAt: Long): Boolean = move(runId, AgentRunStatus.RUNNING, setOf(AgentRunStatus.QUEUED)).also { if (it) running.complete(Unit) }

        override suspend fun finishActiveAgentRun(runId: String, status: String, completedAt: Long, terminalError: String?): Boolean {
            if (holdCancelWriteUntilRunning) withTimeoutOrNull(500) { running.await() }
            return move(runId, status, setOf(AgentRunStatus.QUEUED, AgentRunStatus.RUNNING))
        }

        override suspend fun finishQueuedAgentRun(runId: String, status: String, completedAt: Long, terminalError: String?): Boolean {
            check(!failQueuedWrites) { "disk I/O error" }
            return move(runId, status, setOf(AgentRunStatus.QUEUED))
        }

        override suspend fun finishAgentRun(runId: String, status: String, completedAt: Long, terminalError: String?): Boolean = move(runId, status, setOf(AgentRunStatus.RUNNING))

        override suspend fun updateAgentMessage(message: MessageV2) = Unit

        override suspend fun completeChat(
            userMessages: List<MessageV2>,
            assistantMessages: List<List<MessageV2>>,
            platform: PlatformV2,
            runId: String
        ): Flow<ApiState> {
            providerCalls += runId
            return flowOf(ApiState.Success("reply"), ApiState.Done)
        }
    }

    private companion object {
        const val RUN_ID = "run-1"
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
