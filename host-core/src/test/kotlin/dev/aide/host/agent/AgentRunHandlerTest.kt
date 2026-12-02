package dev.aide.host.agent

import dev.aide.agent.AgentRunEngine
import dev.aide.agent.RunPlanner
import dev.aide.agent.ports.AgentEventSink
import dev.aide.agent.ports.ChangePackets
import dev.aide.agent.ports.RepositoryPorts
import dev.aide.agent.ports.RunPorts
import dev.aide.agent.ports.RunRepository
import dev.aide.agent.ports.Snapshots
import dev.aide.agent.ports.StashReturn
import dev.aide.agent.ports.TaskBranch
import dev.aide.agent.ports.TaskBranches
import dev.aide.agent.ports.TaskRepository
import dev.aide.agent.ports.TaskSnapshot
import dev.aide.agent.ports.TaskStash
import dev.aide.agent.ports.WorkStash
import dev.aide.agent.ports.WorkspaceRestore
import dev.aide.agent.ports.WorkspaceRestoreOutcome
import dev.aide.agent.provider.ModelProvider
import dev.aide.agent.provider.ModelUnavailableException
import dev.aide.domain.AgentRun
import dev.aide.domain.ClientPlatform
import dev.aide.domain.ModelCheckFailure
import dev.aide.domain.AutonomyMode
import dev.aide.domain.Cost
import dev.aide.domain.PlanStep
import dev.aide.domain.RunId
import dev.aide.domain.StepStatus
import dev.aide.domain.Task
import dev.aide.domain.TaskId
import dev.aide.domain.TaskStatus
import dev.aide.host.store.DatabaseFactory
import dev.aide.protocol.ClientMessage
import dev.aide.protocol.HostMessage
import dev.aide.protocol.ProtocolError
import dev.aide.protocol.RequestId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant

/**
 * Обработчик сообщений агента: ручное переопределение семантической группы пакета (T-1.27).
 *
 * Движок здесь не проверяется, но ему нужен минимальный набор портов, как в [RunWorkerTest].
 */
class AgentRunHandlerTest {

    private val requestId = RequestId("req-1")
    private val taskId = TaskId("t-1")
    private val task = Task(
        id = taskId,
        title = "Авторизация",
        prompt = "Сделай выдачу токена",
        branch = "ai/t-1",
        status = TaskStatus.REVIEW,
        createdAt = Instant.fromEpochMilliseconds(1),
    )

    private val store = DatabaseFactory.openInMemory()
    private val handler = AgentRunHandler(
        engine = emptyEngine(),
        runs = store.runs,
        tasks = store.tasks,
        packets = store.packets,
        packetGroupOverrides = store.packetGroupOverrides,
    )

    @AfterTest
    fun tearDown() {
        store.close()
    }

    @Test
    fun `установка группы сохраняет нормализованный override`() {
        runBlocking {
            store.tasks.save(task)

            val response = handler.handle(
                ClientMessage.SetPacketGroup(requestId, taskId, "  Авторизация  "),
                ClientPlatform.UNKNOWN,
            )

            assertEquals(HostMessage.PacketGroupSet(requestId, taskId), response)
            assertEquals("Авторизация", store.packetGroupOverrides.byTask(taskId))
        }
    }

    @Test
    fun `null снимает переопределение группы`() {
        runBlocking {
            store.tasks.save(task)
            store.packetGroupOverrides.upsert(taskId, "Авторизация")

            val response = handler.handle(
                ClientMessage.SetPacketGroup(requestId, taskId, null),
                ClientPlatform.UNKNOWN,
            )

            assertEquals(HostMessage.PacketGroupSet(requestId, taskId), response)
            assertNull(store.packetGroupOverrides.byTask(taskId))
        }
    }

    @Test
    fun `несуществующая задача возвращает NotFound`() {
        runBlocking {
            val response = handler.handle(
                ClientMessage.SetPacketGroup(requestId, TaskId("missing"), "Группа"),
                ClientPlatform.UNKNOWN,
            )

            val failure = assertIs<HostMessage.Failure>(response)
            assertEquals(requestId, failure.requestId)
            assertIs<ProtocolError.NotFound>(failure.error)
        }
    }

    @Test
    fun `мусорная метка группы возвращает Invalid`() {
        runBlocking {
            store.tasks.save(task)

            val response = handler.handle(
                ClientMessage.SetPacketGroup(requestId, taskId, "   "),
                ClientPlatform.UNKNOWN,
            )

            val failure = assertIs<HostMessage.Failure>(response)
            assertEquals(requestId, failure.requestId)
            assertIs<ProtocolError.Invalid>(failure.error)
            assertNull(store.packetGroupOverrides.byTask(taskId))
        }
    }

    @Test
    fun `AgentStatus возвращает сохранённые переопределения групп`() {
        runBlocking {
            store.tasks.save(task)
            store.packetGroupOverrides.upsert(taskId, "Сетевой слой")

            val response = handler.handle(ClientMessage.AgentStatus(requestId), ClientPlatform.UNKNOWN)

            val snapshot = assertIs<HostMessage.AgentSnapshot>(response)
            assertEquals(mapOf(taskId.value to "Сетевой слой"), snapshot.groupOverrides)
        }
    }

    private fun emptyEngine(): AgentRunEngine = AgentRunEngine(
        ports = RunPorts(
            runs = MemoryRunRepository(),
            tasks = MemoryTaskRepository(),
            events = NoopSink,
            packets = noPackets,
        ),
        models = ModelProvider {
            Result.failure(ModelUnavailableException(ModelCheckFailure.NotConfigured))
        },
        planner = RunPlanner { _, _, _ -> listOf(PlanStep(index = 0, summary = "шаг", status = StepStatus.PENDING)) },
        tools = testStepTools(),
        repositories = RepositoryPorts(
            branches = TaskBranches { TaskBranch.Existing },
            snapshots = Snapshots { TaskSnapshot.NoHead },
            workStash = object : WorkStash {
                override suspend fun stash(taskId: TaskId): TaskStash = TaskStash.Nothing
                override suspend fun restore(ref: String, branch: String?): StashReturn = StashReturn.Returned
            },
            restore = WorkspaceRestore { WorkspaceRestoreOutcome.Nothing },
        ),
        clock = { Instant.fromEpochMilliseconds(1) },
    )

    private class MemoryRunRepository : RunRepository {
        private val stored = LinkedHashMap<RunId, AgentRun>()
        override fun save(run: AgentRun) { stored[run.id] = run }
        override fun load(id: RunId): AgentRun? = stored[id]
        override fun unfinished(): List<AgentRun> = emptyList()
    }

    private class MemoryTaskRepository : TaskRepository {
        private val stored = LinkedHashMap<TaskId, Task>()
        override fun save(task: Task) { stored[task.id] = task }
        override fun load(id: TaskId): Task? = stored[id]
        override fun unfinished(): List<Task> = emptyList()
    }

    private object NoopSink : AgentEventSink {
        override suspend fun runStateChanged(run: AgentRun) = Unit
        override suspend fun runProgress(runId: RunId, elapsedMillis: Long, cost: Cost) = Unit
        override suspend fun taskStateChanged(task: Task) = Unit
    }
}
