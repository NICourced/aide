package dev.aide.host.packet

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.aide.domain.ChangePacket
import dev.aide.domain.ChangeSource
import dev.aide.domain.FileChange
import dev.aide.domain.FileChangeKind
import dev.aide.domain.Hunk
import dev.aide.domain.HunkId
import dev.aide.domain.HunkKind
import dev.aide.domain.HunkLine
import dev.aide.domain.LineKind
import dev.aide.domain.PacketId
import dev.aide.domain.PacketStatus
import dev.aide.domain.RiskLevel
import dev.aide.domain.TaskId
import dev.aide.domain.TestState
import dev.aide.domain.TestStatus
import dev.aide.host.git.GitCliFixture
import dev.aide.host.git.JGitRepository
import dev.aide.host.store.HostStore
import dev.aide.host.store.db.HostDatabase
import dev.aide.host.workspace.FileTreeBuilder
import dev.aide.host.workspace.OpenWorkspaces
import dev.aide.host.workspace.OpenedWorkspace
import dev.aide.host.workspace.TempRepoFixture
import dev.aide.host.workspace.Workspace
import dev.aide.host.workspace.WorkspaceBoundaryAdapter
import dev.aide.host.workspace.WorkspaceFileSystem
import dev.aide.protocol.DiffContextSource
import dev.aide.protocol.ProtocolError
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlinx.datetime.Instant

/**
 * Чтение контекста из закреплённых версий пакета (T-1.24).
 *
 * Проверяет, что для переименованного файла OLD-версия читается по прежнему пути,
 * а NEW-версия — по новому.
 */
class PacketContextReaderTest {

    private val repo = TempRepoFixture()
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { HostDatabase.Schema.create(it) }
    private val store = HostStore(HostDatabase(driver))
    private val workspaces = OpenWorkspaces()

    @AfterTest
    fun tearDown() {
        driver.close()
        repo.close()
    }

    @Test
    fun `PACKET_OLD переименованного файла читает старую версию по previousPath`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        val baseCommit = GitCliFixture.headHash(root)
        root.resolve("src/Login.kt").writeText("fun login() = Unit\n")
        GitCliFixture.run(listOf("git", "add", "src/Login.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "исходный файл"), root)

        val taskBranch = "ai/task"
        GitCliFixture.run(listOf("git", "checkout", "-b", taskBranch), root)
        GitCliFixture.run(listOf("git", "mv", "src/Login.kt", "src/Auth.kt"), root)
        root.resolve("src/Auth.kt").writeText("fun auth() = Unit\n")
        GitCliFixture.run(listOf("git", "add", "src/Auth.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "переименование"), root)
        val headCommit = GitCliFixture.headHash(root)

        openWorkspace(root)
        val packet = packet(baseCommit, headCommit)
        store.packets.save(packet)

        val reader = PacketContextReader(workspaces, store)

        val old = reader.read(
            packetId = packet.id,
            revision = packet.revision,
            path = "src/Auth.kt",
            source = DiffContextSource.PACKET_OLD,
            startLine = 1,
            lineCount = 10,
        )
        assertEquals(listOf("fun login() = Unit"), old.lines.map { it.text }, "OLD читает содержимое src/Login.kt")

        val new = reader.read(
            packetId = packet.id,
            revision = packet.revision,
            path = "src/Auth.kt",
            source = DiffContextSource.PACKET_NEW,
            startLine = 1,
            lineCount = 10,
        )
        assertEquals(listOf("fun auth() = Unit"), new.lines.map { it.text }, "NEW читает содержимое src/Auth.kt")
    }

    @Test
    fun `PACKET_OLD переименованного файла читает по старому пути`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        val baseCommit = GitCliFixture.headHash(root)
        root.resolve("src/Login.kt").writeText("fun login() = Unit\n")
        GitCliFixture.run(listOf("git", "add", "src/Login.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "исходный файл"), root)

        val taskBranch = "ai/task"
        GitCliFixture.run(listOf("git", "checkout", "-b", taskBranch), root)
        GitCliFixture.run(listOf("git", "mv", "src/Login.kt", "src/Auth.kt"), root)
        root.resolve("src/Auth.kt").writeText("fun auth() = Unit\n")
        GitCliFixture.run(listOf("git", "add", "src/Auth.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "переименование"), root)
        val headCommit = GitCliFixture.headHash(root)

        openWorkspace(root)
        val packet = packet(baseCommit, headCommit)
        store.packets.save(packet)

        val reader = PacketContextReader(workspaces, store)

        val old = reader.read(
            packetId = packet.id,
            revision = packet.revision,
            path = "src/Login.kt",
            source = DiffContextSource.PACKET_OLD,
            startLine = 1,
            lineCount = 10,
        )
        assertEquals(listOf("fun login() = Unit"), old.lines.map { it.text }, "OLD читается по previousPath")
    }

    @Test
    fun `неизвестный путь отклоняется`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        val baseCommit = GitCliFixture.headHash(root)

        val taskBranch = "ai/task"
        GitCliFixture.run(listOf("git", "checkout", "-b", taskBranch), root)
        root.resolve("src/Login.kt").writeText("fun login(token: String) = Unit\n")
        GitCliFixture.run(listOf("git", "add", "src/Login.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "правка"), root)
        val headCommit = GitCliFixture.headHash(root)

        openWorkspace(root)
        val packet = packet(baseCommit, headCommit)
        store.packets.save(packet)

        val reader = PacketContextReader(workspaces, store)

        val error = assertFailsWith<dev.aide.host.workspace.WorkspaceAccessException> {
            reader.read(
                packetId = packet.id,
                revision = packet.revision,
                path = "src/Unknown.kt",
                source = DiffContextSource.PACKET_OLD,
                startLine = 1,
                lineCount = 10,
            )
        }
        assertIs<ProtocolError.NotFound>(error.error)
    }

    private fun openWorkspace(root: java.nio.file.Path) {
        val workspace = Workspace.open(root)
        val fileSystem = WorkspaceFileSystem(workspace)
        workspaces.add(
            OpenedWorkspace(
                workspace = workspace,
                fileSystem = fileSystem,
                treeBuilder = FileTreeBuilder(fileSystem, workspace),
                boundary = WorkspaceBoundaryAdapter(fileSystem),
                git = JGitRepository.open(root),
            ),
        )
    }

    private fun packet(baseCommit: String, headCommit: String): ChangePacket = ChangePacket(
        id = PacketId("t-1"),
        taskId = TaskId("t-1"),
        revision = 1,
        title = "rename",
        summary = "rename",
        files = listOf(
            FileChange(
                path = "src/Auth.kt",
                changeKind = FileChangeKind.RENAMED,
                hunks = emptyList(),
                addedLines = 0,
                removedLines = 0,
                previousPath = "src/Login.kt",
            ),
        ),
        risk = RiskLevel.NORMAL,
        tests = TestStatus(state = TestState.NOT_RUN),
        source = ChangeSource.AGENT,
        status = PacketStatus.AWAITING_REVIEW,
        branch = "ai/task",
        baseCommit = baseCommit,
        headCommit = headCommit,
        createdAt = Instant.fromEpochMilliseconds(1_758_535_200_000),
    )
}
