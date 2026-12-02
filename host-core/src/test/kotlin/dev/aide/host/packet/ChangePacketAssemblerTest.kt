package dev.aide.host.packet

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.aide.domain.AgentRun
import dev.aide.domain.AutonomyMode
import dev.aide.domain.ChangeProposal
import dev.aide.domain.ChangeSource
import dev.aide.domain.Cost
import dev.aide.domain.FileChange
import dev.aide.domain.FileChangeKind
import dev.aide.domain.Hunk
import dev.aide.domain.HunkExplanation
import dev.aide.domain.HunkId
import dev.aide.agent.ports.PacketExplanations
import dev.aide.agent.ports.PacketExplanation
import dev.aide.domain.HunkKind
import dev.aide.domain.HunkLine
import dev.aide.domain.HunkRisk
import dev.aide.domain.LintFinding
import dev.aide.domain.LineKind
import dev.aide.domain.PacketId
import dev.aide.domain.PacketStatus
import dev.aide.domain.PlanStep
import dev.aide.domain.ProposalId
import dev.aide.domain.RiskLevel
import dev.aide.domain.RunId
import dev.aide.domain.RunState
import dev.aide.domain.SnapshotRef
import dev.aide.domain.Task
import dev.aide.domain.TaskId
import dev.aide.domain.TaskStatus
import dev.aide.domain.TestFailure
import dev.aide.domain.TestReport
import dev.aide.domain.TestState
import dev.aide.domain.TestStatus
import dev.aide.domain.ToolCallId
import dev.aide.domain.addedLines
import dev.aide.domain.removedLines
import dev.aide.fixtures.StageFixtures
import dev.aide.protocol.HostEvent
import dev.aide.host.git.GitCliFixture
import dev.aide.host.git.JGitRepository
import dev.aide.host.server.ClientSessions
import dev.aide.host.store.HostStore
import dev.aide.host.store.db.HostDatabase
import dev.aide.host.workspace.FileTreeBuilder
import dev.aide.host.workspace.OpenWorkspaces
import dev.aide.host.workspace.OpenedWorkspace
import dev.aide.host.workspace.Workspace
import dev.aide.host.workspace.WorkspaceBoundaryAdapter
import dev.aide.host.workspace.WorkspaceFileSystem
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant

/**
 * Сборка неизменяемого пакета изменений после прогона (T-1.24).
 *
 * Проверяет, что пакет собирается из git-diff и неприменённых предложений,
 * сохраняется в базу и рассылается событие.
 */
@Suppress("LargeClass")
class ChangePacketAssemblerTest {

    private val repo = dev.aide.host.workspace.TempRepoFixture()
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { HostDatabase.Schema.create(it) }
    private val store = HostStore(HostDatabase(driver))
    private val sessions = ClientSessions()
    private val workspaces = OpenWorkspaces()

    @AfterTest
    fun tearDown() {
        driver.close()
        repo.close()
    }

    @Test
    fun `пакет собирается из diff между базовой и задачной ветками`() = runBlocking {
        val (root, baseCommit, taskBranch) = prepareRepo()
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = taskBranch)
        val run = run(task.id)

        val assembler = assembler(
            clock = { Instant.fromEpochMilliseconds(1_758_535_200_000) },
        )

        val packet = assembler.publish(task, run)

        assertEquals(PacketId(task.id.value), packet.id)
        assertEquals(1, packet.revision)
        assertEquals(baseCommit, packet.baseCommit)
        assertTrue(packet.headCommit?.isNotEmpty() == true)
        assertEquals(1, packet.files.size)
        assertEquals("src/Login.kt", packet.files.single().path)
        assertEquals(1, packet.addedLines)
        assertEquals(1, packet.removedLines)
        assertEquals(PacketStatus.AWAITING_REVIEW, packet.status)
        assertEquals(ChangeSource.AGENT, packet.source)
    }

    @Test
    fun `пустой diff без предложений даёт пустой пакет с NORMAL риском`() = runBlocking {
        val root = repo.root
        GitCliFixture.createRepo(root)
        GitCliFixture.run(listOf("git", "checkout", "-b", "ai/empty"), root)
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = "ai/empty")
        val run = run(task.id)

        val packet = assembler(
            clock = { Instant.fromEpochMilliseconds(1_758_535_200_000) },
        ).publish(task, run)

        assertTrue(packet.files.isEmpty())
        assertEquals(RiskLevel.NORMAL, packet.risk)
        assertEquals(TestState.NOT_RUN, packet.tests.state)
    }

    @Test
    fun `неприменённое предложение добавляется к файлам пакета`() = runBlocking {
        val (root, _, taskBranch) = prepareRepo()
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = taskBranch)
        val run = run(task.id)
        store.runs.save(run)
        store.proposals.save(
            ChangeProposal(
                id = ProposalId("cp-1"),
                runId = RunId("r-1"),
                callId = ToolCallId("tc-1"),
                tool = "write_file",
                files = listOf(
                    FileChange(
                        path = "src/Proposal.kt",
                        changeKind = FileChangeKind.ADDED,
                        hunks = listOf(
                            Hunk(
                                id = HunkId("h-prop"),
                                filePath = "src/Proposal.kt",
                                startLine = 1,
                                kind = HunkKind.ADD,
                                risk = RiskLevel.NORMAL,
                                lines = listOf(
                                    HunkLine(
                                        kind = LineKind.ADDED,
                                        oldNumber = null,
                                        newNumber = 1,
                                        text = "prop",
                                    ),
                                ),
                            ),
                        ),
                        addedLines = 1,
                        removedLines = 0,
                    ),
                ),
                risk = RiskLevel.NORMAL,
                createdAt = Instant.fromEpochMilliseconds(1_758_535_200_000),
            ),
        )

        val packet = assembler(
            clock = { Instant.fromEpochMilliseconds(1_758_535_200_000) },
        ).publish(task, run)

        assertEquals(2, packet.files.size)
        assertTrue(packet.files.any { it.path == "src/Proposal.kt" })
    }

    @Test
    fun `две ревизии одной задачи сохраняются независимо`() = runBlocking {
        val (root, baseCommit, taskBranch) = prepareRepo()
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = taskBranch)
        val run = run(task.id)
        val assembler = assembler()

        val first = assembler.publish(task, run)
        assertEquals(1, first.revision)

        // Вторая доработка: ещё один коммит в той же ветке.
        root.resolve("src/Login.kt").writeText("fun login(token: String, scope: String) = Unit\n")
        GitCliFixture.run(listOf("git", "add", "src/Login.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "вторая правка"), root)

        val second = assembler.publish(task, run)

        assertEquals(2, second.revision)
        assertEquals(first.id, second.id)
        assertEquals(baseCommit, second.baseCommit, "baseCommit — merge-base, не сдвинулся")
        assertTrue(second.headCommit != first.headCommit, "headCommit изменился")

        val storedFirst = store.packets.load(first.id, 1)
        assertNotNull(storedFirst)
        assertEquals(1, storedFirst.revision)
        assertEquals(first.headCommit, storedFirst.headCommit, "ревизия 1 осталась неизменной")
    }

    @Test
    fun `diff и предложение одного пути объединяются с суммарными плюс-минус и максимальным риском`() = runBlocking {
        val (root, _, taskBranch) = prepareRepo()
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = taskBranch)
        val run = run(task.id)
        store.runs.save(run)

        // diff: src/Login.kt поменялся (1 удалена, 1 добавлена).
        // proposal: тот же путь, добавляет ещё одну строку (0 удалено, 1 добавлено), риск HIGH.
        store.proposals.save(
            ChangeProposal(
                id = ProposalId("cp-1"),
                runId = run.id,
                callId = ToolCallId("tc-1"),
                tool = "write_file",
                files = listOf(
                    FileChange(
                        path = "src/Login.kt",
                        changeKind = FileChangeKind.MODIFIED,
                        hunks = listOf(
                            Hunk(
                                id = HunkId("h-prop"),
                                filePath = "src/Login.kt",
                                startLine = 2,
                                kind = HunkKind.ADD,
                                risk = RiskLevel.RISKY,
                                lines = listOf(
                                    HunkLine(
                                        kind = LineKind.ADDED,
                                        oldNumber = null,
                                        newNumber = 2,
                                        text = "// proposal",
                                    ),
                                ),
                            ),
                        ),
                        addedLines = 1,
                        removedLines = 0,
                    ),
                ),
                risk = RiskLevel.RISKY,
                createdAt = Instant.fromEpochMilliseconds(1_758_535_200_000),
            ),
        )

        val packet = assembler().publish(task, run)

        assertEquals(1, packet.files.size, "diff и proposal одного пути объединены в один FileChange")
        val file = packet.files.single()
        assertEquals("src/Login.kt", file.path)
        assertEquals(2, file.addedLines, "1 добавлена diff + 1 proposal")
        assertEquals(1, file.removedLines, "1 удалена diff")
        assertEquals(2, file.hunks.size, "hunk'и обоих источников присутствуют")
        assertEquals("src/Login.kt:1-1#1", file.hunks[0].id.value, "первый hunk получает суффикс #1")
        assertEquals("h-prop#2", file.hunks[1].id.value, "второй hunk получает суффикс #2")
        assertEquals(RiskLevel.RISKY, packet.risk, "максимальный риск из diff NORMAL и proposal RISKY")
    }

    @Test
    fun `TestStatus пакета берётся из run testReport`() = runBlocking {
        val (root, _, taskBranch) = prepareRepo()
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = taskBranch)
        val run = run(
            task.id,
            testReport = TestReport(
                state = TestState.RED,
                failures = listOf(TestFailure(name = "com.example.LoginTest.shouldLogin")),
                lintFindings = listOf(
                    LintFinding(file = "src/Login.kt", line = 3, rule = "UnusedImport", message = "import"),
                ),
            ),
        )

        val packet = assembler().publish(task, run)

        assertEquals(TestState.RED, packet.tests.state)
        assertEquals(listOf("com.example.LoginTest.shouldLogin"), packet.tests.failed)
        assertEquals(1, packet.tests.lintFindings)
    }

    @Test
    fun `после сборки рассылается событие ChangePacketRecorded`() = runBlocking {
        val (root, _, taskBranch) = prepareRepo()
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = taskBranch)
        val run = run(task.id)
        val recording = RecordingClientSessions()

        val packet = assembler(sessions = recording).publish(task, run)

        val event = recording.events.filterIsInstance<HostEvent.ChangePacketRecorded>().singleOrNull()
        assertNotNull(event, "событие ChangePacketRecorded должно быть разослано")
        assertEquals(packet.id, event.packet.id)
        assertEquals(packet.revision, event.packet.revision)
    }

    @Test
    fun `при merge предложения и rename previousPath берётся из rename`() = runBlocking {
        val (root, _, taskBranch) = prepareRepoWithCleanRename()
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = taskBranch)
        val run = run(task.id)
        store.runs.save(run)

        // proposal по новому пути без previousPath
        store.proposals.save(
            ChangeProposal(
                id = ProposalId("cp-1"),
                runId = run.id,
                callId = ToolCallId("tc-1"),
                tool = "write_file",
                files = listOf(
                    FileChange(
                        path = "src/Renamed.kt",
                        changeKind = FileChangeKind.MODIFIED,
                        hunks = listOf(
                            Hunk(
                                id = HunkId("h-prop"),
                                filePath = "src/Renamed.kt",
                                startLine = 2,
                                kind = HunkKind.ADD,
                                risk = RiskLevel.NORMAL,
                                lines = listOf(
                                    HunkLine(
                                        kind = LineKind.ADDED,
                                        oldNumber = null,
                                        newNumber = 2,
                                        text = "// proposal",
                                    ),
                                ),
                            ),
                        ),
                        addedLines = 1,
                        removedLines = 0,
                    ),
                ),
                risk = RiskLevel.NORMAL,
                createdAt = Instant.fromEpochMilliseconds(1_758_535_200_000),
            ),
        )

        val packet = assembler().publish(task, run)

        val file = packet.files.single { it.path == "src/Renamed.kt" }
        assertEquals("src/Login.kt", file.previousPath, "previousPath берётся из rename, а не из proposal")
    }

    @Test
    fun `точные поля пакета заполнены из задачи и прогона`() = runBlocking {
        val (root, baseCommit, taskBranch) = prepareRepo()
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = taskBranch)
        val run = run(task.id)
        val clock = Instant.fromEpochMilliseconds(1_758_535_200_000)

        val packet = assembler(clock = { clock }).publish(task, run)

        assertEquals(PacketId(task.id.value), packet.id)
        assertEquals(1, packet.revision)
        assertEquals(task.id, packet.taskId)
        assertEquals(task.title, packet.title)
        assertEquals("первый шаг", packet.summary)
        assertEquals(task.branch, packet.branch)
        assertEquals(baseCommit, packet.baseCommit)
        assertTrue(packet.headCommit?.isNotEmpty() == true)
        assertEquals(run.snapshots.firstOrNull(), packet.snapshotRef)
        assertEquals(ChangeSource.AGENT, packet.source)
        assertEquals(PacketStatus.AWAITING_REVIEW, packet.status)
        assertEquals(clock, packet.createdAt)
    }

    @Test
    fun `explainer возвращает объяснения — они сохраняются на своих hunk'ах`() = runBlocking {
        val (root, _, taskBranch) = prepareRepo()
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = taskBranch)
        val run = run(task.id)
        val hunkId = HunkId("src/Login.kt:1-1")
        val explainer = PacketExplanations { _, _, files ->
            PacketExplanation(
                mapOf(
                    hunkId to HunkExplanation(
                        what = "Заменил параметр",
                        why = "Добавить scope",
                    ),
                ) + files.flatMap { it.hunks }.filter { it.id != hunkId }.associate {
                    it.id to HunkExplanation(what = "другое", why = "причина")
                }
            )
        }

        val packet = assembler(explainer = explainer).publish(task, run)

        val file = packet.files.single { it.path == "src/Login.kt" }
        val hunk = file.hunks.single { it.id == hunkId }
        assertEquals("Заменил параметр", hunk.explanation?.what)
        assertEquals("Добавить scope", hunk.explanation?.why)
    }

    @Test
    fun `semanticGroup от explainer'а попадает в пакет`() {
        runBlocking {
            val (root, _, taskBranch) = prepareRepo()
            openWorkspace(root)
            val task = task(baseBranch = "master", branch = taskBranch)
            val run = run(task.id)
            val explainer = PacketExplanations { _, _, _ ->
                PacketExplanation(emptyMap(), semanticGroup = "Авторизация")
            }

            val packet = assembler(explainer = explainer).publish(task, run)

            assertEquals("Авторизация", packet.semanticGroup)
        }
    }

    @Test
    fun `explainer вернул null-метку — semanticGroup пакета null`() {
        runBlocking {
            val (root, _, taskBranch) = prepareRepo()
            openWorkspace(root)
            val task = task(baseBranch = "master", branch = taskBranch)
            val run = run(task.id)

            val packet = assembler().publish(task, run)

            assertNull(packet.semanticGroup)
        }
    }

    @Test
    fun `пустая map explainer'а даёт пакет с null explanation`() = runBlocking {
        val (root, _, taskBranch) = prepareRepo()
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = taskBranch)
        val run = run(task.id)

        val packet = assembler().publish(task, run)

        assertTrue(packet.files.all { file -> file.hunks.all { it.explanation == null } })
    }

    @Test
    fun `explainer вызывается ровно один раз на ревизию`() = runBlocking {
        val (root, _, taskBranch) = prepareRepo()
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = taskBranch)
        val run = run(task.id)
        var calls = 0
        val explainer = PacketExplanations { _, _, _ ->
            calls++
            PacketExplanation(emptyMap())
        }
        val asm = assembler(explainer = explainer)

        asm.publish(task, run)
        root.resolve("src/Login.kt").writeText("fun login(token: String, scope: String) = Unit\n")
        GitCliFixture.run(listOf("git", "add", "src/Login.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "вторая правка"), root)
        asm.publish(task, run)

        assertEquals(2, calls, "по одному вызову explainer на каждую ревизию")
        val first = store.packets.load(PacketId(task.id.value), 1)
        assertNotNull(first)
        assertTrue(first.files.firstOrNull()?.hunks?.firstOrNull()?.explanation == null)
    }

    @Test
    fun `пакет из 20 hunk'ов в одном файле получает свои объяснения через сборщик`() = runBlocking {
        val path = "service/MegaService.kt"
        val pair = StageFixtures.singleFilePair()
        val (root, _, taskBranch) = prepareRepoWithContent(path, pair.base, pair.changed)
        openWorkspace(root)
        val task = task(baseBranch = "master", branch = taskBranch)
        val run = run(task.id)
        val explainer = PacketExplanations { _, _, files ->
            PacketExplanation(
                files.flatMap { it.hunks }.associate {
                    it.id to HunkExplanation(
                        what = "что-${it.id.value}",
                        why = "зачем-${it.id.value}",
                    )
                }
            )
        }

        val packet = assembler(explainer = explainer).publish(task, run)
        val stored = store.packets.load(packet.id, packet.revision)
        assertNotNull(stored, "пакет должен лежать в store")
        val file = stored.files.single { it.path == path }
        assertEquals(20, file.hunks.size, "ровно 20 hunk'ов в одном файле")
        file.hunks.forEach { hunk ->
            assertEquals("что-${hunk.id.value}", hunk.explanation?.what, "своё what для ${hunk.id.value}")
            assertEquals("зачем-${hunk.id.value}", hunk.explanation?.why, "своё why для ${hunk.id.value}")
        }
    }

    @Test
    fun `изменение sql даёт DATABASE_SCHEMA в рисках hunk'а независимо от модели`() {
        runBlocking {
            val (root, _, taskBranch) = prepareRepoWithContent(
                "db/migration/001.sql",
                "CREATE TABLE t (id INT);\n",
                "CREATE TABLE t (id INT, name TEXT);\n",
            )
            openWorkspace(root)
            val task = task(baseBranch = "master", branch = taskBranch)
            val run = run(task.id)

            val packet = assembler().publish(task, run)

            val hunk = packet.files.single().hunks.single()
            assertEquals(listOf(HunkRisk.DATABASE_SCHEMA), hunk.explanation?.risks)
        }
    }

    @Test
    fun `связи hunk'а строятся по графу импортов`() {
        runBlocking {
            val root = repo.root
            GitCliFixture.createEmptyRepo(root)
            root.resolve("src/a/Used.kt").parent?.createDirectories()
            root.resolve("src/a/Used.kt").writeText("package a\nclass Used\n")
            root.resolve("src/b/Importer.kt").parent?.createDirectories()
            root.resolve("src/b/Importer.kt").writeText("package b\nimport a.Used\n")
            GitCliFixture.run(listOf("git", "add", "."), root)
            GitCliFixture.run(listOf("git", "commit", "-m", "base"), root)
            val taskBranch = "ai/task"
            GitCliFixture.run(listOf("git", "checkout", "-b", taskBranch), root)
            root.resolve("src/a/Used.kt").writeText("package a\nclass Used(val x: Int)\n")
            GitCliFixture.run(listOf("git", "add", "."), root)
            GitCliFixture.run(listOf("git", "commit", "-m", "change"), root)
            openWorkspace(root)
            val task = task(baseBranch = "master", branch = taskBranch)
            val run = run(task.id)

            val packet = assembler().publish(task, run)

            val hunk = packet.files.single { it.path == "src/a/Used.kt" }.hunks.single()
            assertEquals(listOf("src/b/Importer.kt"), hunk.explanation?.relatedFiles)
        }
    }

    @Test
    fun `связи от модели перезаписываются графом импортов`() {
        runBlocking {
            val (root, _, taskBranch) = prepareRepo()
            openWorkspace(root)
            val task = task(baseBranch = "master", branch = taskBranch)
            val run = run(task.id)
            val hunkId = HunkId("src/Login.kt:1-1")
            val explainer = PacketExplanations { _, _, files ->
                PacketExplanation(
                    files.flatMap { it.hunks }.associate {
                        it.id to HunkExplanation(
                            what = "что",
                            why = "зачем",
                            relatedFiles = listOf("model/fake.kt"),
                        )
                    }
                )
            }

            val packet = assembler(explainer = explainer).publish(task, run)

            val hunk = packet.files.single().hunks.single { it.id == hunkId }
            assertEquals(emptyList<String>(), hunk.explanation?.relatedFiles, "связи модели заменены графом")
        }
    }

    @Test
    fun `модель не ответила но есть связи — объяснение создаётся с пустыми what why`() {
        runBlocking {
            val root = repo.root
            GitCliFixture.createEmptyRepo(root)
            root.resolve("src/a/Used.kt").parent?.createDirectories()
            root.resolve("src/a/Used.kt").writeText("package a\nclass Used\n")
            root.resolve("src/b/Importer.kt").parent?.createDirectories()
            root.resolve("src/b/Importer.kt").writeText("package b\nimport a.Used\n")
            GitCliFixture.run(listOf("git", "add", "."), root)
            GitCliFixture.run(listOf("git", "commit", "-m", "base"), root)
            val taskBranch = "ai/task"
            GitCliFixture.run(listOf("git", "checkout", "-b", taskBranch), root)
            root.resolve("src/a/Used.kt").writeText("package a\nclass Used(val x: Int)\n")
            GitCliFixture.run(listOf("git", "add", "."), root)
            GitCliFixture.run(listOf("git", "commit", "-m", "change"), root)
            openWorkspace(root)
            val task = task(baseBranch = "master", branch = taskBranch)
            val run = run(task.id)

            val packet = assembler().publish(task, run)

            val hunk = packet.files.single { it.path == "src/a/Used.kt" }.hunks.single()
            assertEquals("", hunk.explanation?.what)
            assertEquals("", hunk.explanation?.why)
            assertEquals(listOf("src/b/Importer.kt"), hunk.explanation?.relatedFiles)
        }
    }

    @Test
    fun `модель прислала DEFAULT_BEHAVIOR — он сохраняется в рисках`() {
        runBlocking {
            val (root, _, taskBranch) = prepareRepo()
            openWorkspace(root)
            val task = task(baseBranch = "master", branch = taskBranch)
            val run = run(task.id)
            val hunkId = HunkId("src/Login.kt:1-1")
            val explainer = PacketExplanations { _, _, files ->
                PacketExplanation(
                    files.flatMap { it.hunks }.associate {
                        it.id to HunkExplanation(
                            what = "что",
                            why = "зачем",
                            risks = listOf(HunkRisk.DEFAULT_BEHAVIOR),
                        )
                    }
                )
            }

            val packet = assembler(explainer = explainer).publish(task, run)

            val hunk = packet.files.single().hunks.single { it.id == hunkId }
            assertEquals(listOf(HunkRisk.DEFAULT_BEHAVIOR), hunk.explanation?.risks)
        }
    }

    @Test
    fun `модель прислала DATABASE_SCHEMA для обычного файла — в списке его нет`() {
        runBlocking {
            val (root, _, taskBranch) = prepareRepo()
            openWorkspace(root)
            val task = task(baseBranch = "master", branch = taskBranch)
            val run = run(task.id)
            val hunkId = HunkId("src/Login.kt:1-1")
            val explainer = PacketExplanations { _, _, files ->
                PacketExplanation(
                    files.flatMap { it.hunks }.associate {
                        it.id to HunkExplanation(
                            what = "что",
                            why = "зачем",
                            risks = listOf(HunkRisk.DATABASE_SCHEMA),
                        )
                    }
                )
            }

            val packet = assembler(explainer = explainer).publish(task, run)

            val hunk = packet.files.single().hunks.single { it.id == hunkId }
            assertTrue(HunkRisk.DATABASE_SCHEMA !in (hunk.explanation?.risks ?: emptyList()))
        }
    }

    private class RecordingClientSessions : ClientSessions() {
        val events = mutableListOf<HostEvent>()
        override suspend fun broadcast(event: HostEvent) {
            events += event
            super.broadcast(event)
        }
    }

    private fun fixedClock(): () -> Instant = { Instant.fromEpochMilliseconds(1_758_535_200_000) }

    private fun assembler(
        sessions: ClientSessions = this.sessions,
        clock: () -> Instant = fixedClock(),
        explainer: PacketExplanations = PacketExplanations { _, _, _ -> PacketExplanation(emptyMap()) },
    ): ChangePacketAssembler = ChangePacketAssembler(
        workspaces = workspaces,
        store = store,
        sessions = sessions,
        clock = clock,
        explainer = explainer,
    )

    private fun prepareRepo(): Triple<Path, String, String> {
        val root = repo.root
        GitCliFixture.createRepo(root)
        val baseCommit = GitCliFixture.headHash(root)
        val taskBranch = "ai/task"
        GitCliFixture.run(listOf("git", "checkout", "-b", taskBranch), root)
        root.resolve("src/Login.kt").writeText("fun login(token: String) = Unit\n")
        GitCliFixture.run(listOf("git", "add", "src/Login.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "правка"), root)
        return Triple(root, baseCommit, taskBranch)
    }

    private fun prepareRepoWithContent(
        path: String,
        base: String,
        changed: String,
    ): Triple<Path, String, String> {
        val root = repo.root
        GitCliFixture.createEmptyRepo(root)
        root.resolve(path).parent?.createDirectories()
        root.resolve(path).writeText(base)
        GitCliFixture.run(listOf("git", "add", path), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "base"), root)
        val baseCommit = GitCliFixture.headHash(root)
        val taskBranch = "ai/task"
        GitCliFixture.run(listOf("git", "checkout", "-b", taskBranch), root)
        root.resolve(path).writeText(changed)
        GitCliFixture.run(listOf("git", "add", path), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "changed"), root)
        return Triple(root, baseCommit, taskBranch)
    }

    private fun prepareRepoWithCleanRename(): Triple<Path, String, String> {
        val root = repo.root
        GitCliFixture.createRepo(root)
        val baseCommit = GitCliFixture.headHash(root)
        val taskBranch = "ai/task"
        GitCliFixture.run(listOf("git", "checkout", "-b", taskBranch), root)
        GitCliFixture.run(listOf("git", "mv", "src/Login.kt", "src/Renamed.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "переименование"), root)
        return Triple(root, baseCommit, taskBranch)
    }

    private fun openWorkspace(root: Path) {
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

    private fun task(baseBranch: String, branch: String): Task = Task(
        id = TaskId("t-1"),
        title = "Авторизация",
        prompt = "Сделай вход",
        branch = branch,
        baseBranch = baseBranch,
        status = TaskStatus.RUNNING,
        createdAt = Instant.fromEpochMilliseconds(1_758_535_200_000),
    )

    private fun run(
        taskId: TaskId,
        testReport: TestReport? = null,
    ): AgentRun = AgentRun(
        id = RunId("r-1"),
        taskId = taskId,
        state = RunState.FINISHED,
        mode = AutonomyMode.ASK_BEFORE_CHANGES,
        plan = listOf(PlanStep(index = 0, summary = "первый шаг", status = dev.aide.domain.StepStatus.DONE)),
        snapshots = listOf(SnapshotRef("refs/ai/snap/1")),
        startedAt = Instant.fromEpochMilliseconds(1_758_535_200_000),
        finishedAt = Instant.fromEpochMilliseconds(1_758_535_206_000),
        elapsedMillis = 60000,
        cost = Cost(amountMicros = 0, known = true),
        testReport = testReport,
    )
}
