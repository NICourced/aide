package dev.aide.host.packet

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.aide.domain.ChangePacket
import dev.aide.domain.ClientPlatform
import dev.aide.domain.DecisionScope
import dev.aide.domain.DecisionValue
import dev.aide.domain.PacketId
import dev.aide.domain.AgentRun
import dev.aide.domain.AutonomyMode
import dev.aide.domain.Cost
import dev.aide.domain.PacketStatus
import dev.aide.domain.RunId
import dev.aide.domain.RunState
import dev.aide.domain.Task
import dev.aide.domain.TaskId
import dev.aide.domain.TaskStatus
import dev.aide.host.git.GitCliFixture
import dev.aide.host.git.JGitRepository
import dev.aide.host.git.MergeOutcome
import dev.aide.host.git.snapshotRefName
import dev.aide.host.store.DatabaseFactory
import dev.aide.host.store.HostStore
import dev.aide.host.store.StoreFixtures
import dev.aide.host.store.db.HostDatabase
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant

/** Принятие пакета как мерж ветки задачи (T-1.20). */
class AcceptPacketOperationTest {

    private val clockTime = Instant.parse("2026-09-22T12:00:00Z")
    private val clockEpochMillis = clockTime.toEpochMilliseconds()
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { HostDatabase.Schema.create(it) }
    private val store = HostStore(HostDatabase(driver))
    private val operation = AcceptPacketOperation(
        packets = store.packets,
        decisions = store.decisions,
        tasks = store.tasks,
        runs = store.runs,
        clock = { clockTime },
    )

    private fun acceptBlocking(
        packetId: PacketId,
        git: JGitRepository,
        platform: ClientPlatform,
    ): AcceptPacketOutcome = runBlocking { operation.accept(packetId, git, platform) }
    private val tempDirs = mutableListOf<Path>()

    @AfterTest
    fun tearDown() {
        driver.close()
        tempDirs.forEach { it.toFile().deleteRecursively() }
    }

    @Test
    fun `принятие выполняет мерж и сохраняет решение ACCEPTED с платформой`() {
        val (root, packet) = repoWithPacket()

        JGitRepository.open(root).use { git ->
            val outcome = assertIs<AcceptPacketOutcome.Accepted>(
                acceptBlocking(packet.id, git, ClientPlatform.ANDROID),
            )

            assertEquals(git.headCommit().take(7), outcome.mergeCommit.take(7), "mergeCommit — HEAD базы")
            val saved = store.decisions.forPacket(packet.id)
            assertEquals(1, saved.size)
            assertEquals(DecisionScope.PACKET, saved.single().scope)
            assertEquals(DecisionValue.ACCEPTED, saved.single().value)
            assertEquals(ClientPlatform.ANDROID, saved.single().clientPlatform)
            assertEquals(packet.revision, saved.single().packetRevision)
        }
    }

    @Test
    fun `решение ACCEPTED переживает переоткрытие базы`() {
        val directory = Files.createTempDirectory("aide-accept-restart-")
        tempDirs.add(directory)
        val path = directory.resolve("host.db")

        DatabaseFactory.open(path).use { fileStore ->
            val (root, packet) = repoWithPacket(store = fileStore)
            val reopenedOp = AcceptPacketOperation(
                packets = fileStore.packets,
                decisions = fileStore.decisions,
                tasks = fileStore.tasks,
                runs = fileStore.runs,
                clock = { clockTime },
            )
            JGitRepository.open(root).use { git ->
                runBlocking { reopenedOp.accept(packet.id, git, ClientPlatform.DESKTOP_LINUX) }
            }
        }

        DatabaseFactory.open(path).use { fileStore ->
            val packetId = PacketId("p-accept")
            val saved = fileStore.decisions.forPacket(packetId).single()
            assertEquals(DecisionValue.ACCEPTED, saved.value)
            assertEquals(ClientPlatform.DESKTOP_LINUX, saved.clientPlatform)
        }
    }

    @Test
    fun `повторное принятие отклоняется и не меняет HEAD`() {
        val (root, packet) = repoWithPacket()

        JGitRepository.open(root).use { git ->
            acceptBlocking(packet.id, git, ClientPlatform.ANDROID)
            val headAfterFirst = git.headCommit()

            val outcome = assertIs<AcceptPacketOutcome.Invalid>(
                acceptBlocking(packet.id, git, ClientPlatform.ANDROID),
            )

            assertTrue(outcome.reason.isNotBlank())
            assertEquals(headAfterFirst, git.headCommit(), "HEAD не сдвинулся при повторе")
            assertEquals(1, store.decisions.forPacket(packet.id).size, "решение одно")
        }
    }

    @Test
    fun `конфликт возвращает MergeConflict без записи решения и оставляет дерево чистым`() {
        val (root, packet) = repoWithPacket { root, packet ->
            GitCliFixture.run(listOf("git", "checkout", "master"), root)
            root.resolve("src/Main.kt").writeText("fun main() = \"base conflict\"\n")
            GitCliFixture.run(listOf("git", "add", "src/Main.kt"), root)
            GitCliFixture.run(listOf("git", "commit", "-m", "база трогает Main"), root)
            GitCliFixture.run(listOf("git", "checkout", packet.branch), root)
            root.resolve("src/Main.kt").writeText("fun main() = \"task conflict\"\n")
            GitCliFixture.run(listOf("git", "add", "src/Main.kt"), root)
            GitCliFixture.run(listOf("git", "commit", "-m", "задача трогает Main"), root)
            GitCliFixture.run(listOf("git", "checkout", "master"), root)
        }
        val headBefore = GitCliFixture.headHash(root)

        JGitRepository.open(root).use { git ->
            val outcome = assertIs<AcceptPacketOutcome.MergeConflict>(
                acceptBlocking(packet.id, git, ClientPlatform.ANDROID),
            )

            assertEquals(listOf("src/Main.kt"), outcome.paths)
            assertEquals(headBefore, GitCliFixture.headHash(root), "HEAD базы не сдвинулся")
            assertTrue(GitCliFixture.porcelainLines(root).isEmpty(), "дерево чистое")
            assertTrue(store.decisions.forPacket(packet.id).isEmpty(), "решение не записано")
        }
    }

    @Test
    fun `перед мержом создаётся снапшот базовой ветки с меткой accept-packetId`() {
        val (root, packet) = repoWithPacket()
        val baseHeadBefore = GitCliFixture.headHash(root)

        JGitRepository.open(root).use { git ->
            acceptBlocking(packet.id, git, ClientPlatform.ANDROID)

            val snapshotRef = snapshotRefName(clockEpochMillis, "accept-${packet.id.value}")
            assertEquals(baseHeadBefore, GitCliFixture.hashOf(root, snapshotRef), "снапшот на HEAD базы")
        }
    }

    @Test
    fun `неизвестный пакет возвращает NotFound`() {
        val root = GitCliFixture.createRepo(tempDir("aide-git-"))

        JGitRepository.open(root).use { git ->
            val outcome = acceptBlocking(PacketId("p-missing"), git, ClientPlatform.ANDROID)

            assertEquals(AcceptPacketOutcome.NotFound, outcome)
        }
    }

    @Test
    fun `отсутствие базовой ветки у задачи возвращает Internal`() {
        val (root, packet) = repoWithPacket(taskBaseBranch = null)

        JGitRepository.open(root).use { git ->
            val outcome = assertIs<AcceptPacketOutcome.Internal>(
                acceptBlocking(packet.id, git, ClientPlatform.ANDROID),
            )

            assertTrue(outcome.message.isNotBlank())
        }
    }

    @Test
    fun `активный прогон задачи возвращает TaskHasActiveRun и не мержит`() {
        val (root, packet) = repoWithPacket()
        store.runs.save(activeRun(taskId = packet.taskId, state = RunState.RUNNING))
        val headBefore = GitCliFixture.headHash(root)

        JGitRepository.open(root).use { git ->
            val outcome = assertIs<AcceptPacketOutcome.TaskHasActiveRun>(
                acceptBlocking(packet.id, git, ClientPlatform.ANDROID),
            )

            assertEquals(RunState.RUNNING, outcome.state)
            assertEquals(headBefore, GitCliFixture.headHash(root), "HEAD не сдвинулся")
            assertTrue(store.decisions.forPacket(packet.id).isEmpty(), "решение не записано")
        }
    }

    @Test
    fun `параллельные принятия сериализуются и только один мержит`() {
        runBlocking(Dispatchers.Default) {
            val (root, packet) = repoWithPacket()
            JGitRepository.open(root).use { git ->
                val ready = CountDownLatch(2)
                val start = CountDownLatch(1)
                val outcomes = mutableListOf<AcceptPacketOutcome>()

                val first = async {
                    ready.countDown()
                    start.await()
                    operation.accept(packet.id, git, ClientPlatform.ANDROID)
                }
                val second = async {
                    ready.countDown()
                    start.await()
                    operation.accept(packet.id, git, ClientPlatform.ANDROID)
                }

                ready.await()
                start.countDown()
                outcomes.addAll(awaitAll(first, second))

                assertEquals(1, outcomes.filterIsInstance<AcceptPacketOutcome.Accepted>().size, "ровно один мерж")
                assertEquals(1, outcomes.filterIsInstance<AcceptPacketOutcome.Invalid>().size, "ровно один отказ")
                assertEquals(1, store.decisions.forPacket(packet.id).size, "одно решение записано")
            }
        }
    }

    /** Репозиторий с веткой задачи и пакетом в базе; возвращает корень и пакет. */
    private fun repoWithPacket(
        taskBaseBranch: String? = "master",
        store: HostStore = this.store,
        customize: (root: Path, packet: ChangePacket) -> Unit = { _, _ -> },
    ): Pair<Path, ChangePacket> {
        val root = GitCliFixture.createRepo(tempDir("aide-git-"))
        GitCliFixture.run(listOf("git", "add", "-A"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "правки приняты"), root)
        GitCliFixture.run(listOf("git", "checkout", "-b", "ai/t-1"), root)
        root.resolve("src/Main.kt").writeText("fun main() = \"done\"\n")
        GitCliFixture.run(listOf("git", "add", "src/Main.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "шаг задачи"), root)
        GitCliFixture.run(listOf("git", "checkout", "master"), root)

        val task = StoreFixtures.task.copy(
            id = TaskId("t-accept"),
            branch = "ai/t-1",
            baseBranch = taskBaseBranch,
            status = TaskStatus.REVIEW,
        )
        store.tasks.save(task)
        val packet = StoreFixtures.packet.copy(
            id = PacketId("p-accept"),
            taskId = task.id,
            branch = "ai/t-1",
            headCommit = GitCliFixture.hashOf(root, "refs/heads/ai/t-1"),
        )
        store.packets.save(packet)
        customize(root, packet)
        return root to packet
    }

    private fun tempDir(prefix: String): Path {
        val dir = Files.createTempDirectory(prefix)
        tempDirs.add(dir)
        return dir
    }

    private fun activeRun(taskId: TaskId, state: RunState): AgentRun = AgentRun(
        id = RunId("r-active"),
        taskId = taskId,
        state = state,
        mode = AutonomyMode.ASK_BEFORE_CHANGES,
        startedAt = Instant.fromEpochMilliseconds(1_758_535_200_000),
        elapsedMillis = 0,
        cost = Cost(amountMicros = 0, known = true),
    )
}
