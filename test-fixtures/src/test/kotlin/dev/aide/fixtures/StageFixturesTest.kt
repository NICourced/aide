package dev.aide.fixtures

import dev.aide.domain.ChangePacket
import dev.aide.domain.FileChangeKind
import dev.aide.domain.LineKind
import dev.aide.host.diff.LineDiffEngine
import dev.aide.host.diff.TextDiffInput
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.diff.DiffEntry
import org.eclipse.jgit.diff.RenameDetector
import org.eclipse.jgit.lib.Constants
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверки генератора фикстур этапа (T-1.55).
 *
 * Каждая проверка построена так, чтобы ловить перечисленные в плане поломки:
 * - сдвиг зазора между регионами до 6 строк ломает счётчики hunk'ов;
 * - замена xorshift64* на kotlin.Random ломает детерминизм при смене версии Kotlin;
 * - сериализация не доменным CBOR ломает round-trip;
 * - пропуск staged delete ломает проверку статуса репозитория.
 */
@OptIn(ExperimentalSerializationApi::class)
class StageFixturesTest {

    private val cbor = Cbor { ignoreUnknownKeys = true }

    /** Проверяет, что два каталога с артефактами побайтово равны (метаданные .git игнорируются). */
    private fun assertDirectoriesEqual(expected: File, actual: File) {
        val expectedFiles = expected.walkTopDown()
            .filter { it.isFile && ".git" !in it.relativeTo(expected).invariantSeparatorsPath }
            .sortedBy { it.relativeTo(expected).path }
            .toList()
        val actualFiles = actual.walkTopDown()
            .filter { it.isFile && ".git" !in it.relativeTo(actual).invariantSeparatorsPath }
            .sortedBy { it.relativeTo(actual).path }
            .toList()
        assertEquals(
            expectedFiles.map { it.relativeTo(expected).path },
            actualFiles.map { it.relativeTo(actual).path },
            "списки файлов артефактов должны совпадать",
        )
        expectedFiles.zip(actualFiles).forEach { (e, a) ->
            assertContentEquals(e.readBytes(), a.readBytes(), "${e.relativeTo(expected).path} differs")
        }
    }

    @Test
    fun `два запуска generateAll в разные каталоги дают побайтово равные артефакты`() {
        val first = createTempDirectory("stage-first")
        val second = createTempDirectory("stage-second")

        StageFixtures.generateAll(first)
        StageFixtures.generateAll(second)

        assertDirectoriesEqual(first, second)
    }

    @Test
    fun `повторный generateAll в тот же каталог дает те же коммиты и статус`() {
        val dir = createTempDirectory("stage-same")

        StageFixtures.generateAll(dir)
        val first = repoState(File(dir, "repos/working"))

        StageFixtures.generateAll(dir)
        val second = repoState(File(dir, "repos/working"))

        assertEquals(first.commitMessages, second.commitMessages)
        assertEquals(first.headHash, second.headHash)
        assertEquals(first.status, second.status)
    }

    @Test
    fun `повторное создание рабочего репозитория дает те же коммиты и статус`() {
        val first = createTempDirectory("repo-first")
        val second = createTempDirectory("repo-second")

        StageFixtures.createWorkingRepo(first).use { git1 ->
            StageFixtures.createWorkingRepo(second).use { git2 ->
                assertEquals(commitMessages(git1), commitMessages(git2))
                assertEquals(headHash(git1), headHash(git2))
                assertEquals(statusSummary(git1), statusSummary(git2))

                assertEquals(1, statusSummary(git1).modified, "одно изменение")
                assertEquals(1, statusSummary(git1).renamed, "одно переименование")
                assertEquals(1, statusSummary(git1).deleted, "одно удаление")
                assertEquals(1, statusSummary(git1).untracked, "один неотслеживаемый файл")
            }
        }
    }

    @Test
    fun `пустой репозиторий не имеет HEAD`() {
        val dir = createTempDirectory("repo-empty")
        StageFixtures.createEmptyRepo(dir).use { git ->
            assertNull(git.repository.resolve(Constants.HEAD), "HEAD не должен существовать")
        }
    }

    @Test
    fun `packetTwelveFiles содержит ровно 12 файлов и 40 hunkов`() {
        val packet = StageFixtures.packetTwelveFiles()

        assertEquals(12, packet.files.size)
        assertEquals(40, packet.files.sumOf { it.hunks.size })
        assertTrue(packet.files.all { it.changeKind != FileChangeKind.DELETED })
    }

    @Test
    fun `packetSingleFile содержит ровно 20 hunkов в одном файле`() {
        val packet = StageFixtures.packetSingleFile()

        assertEquals(1, packet.files.size)
        assertEquals(20, packet.files.single().hunks.size)
    }

    @Test
    fun `packetSingleFile касается первой и последней строк`() {
        val packet = StageFixtures.packetSingleFile()
        val hunks = packet.files.single().hunks

        assertEquals(1, hunks.first().startLine)
        assertEquals(SINGLE_FILE_BASE_LINES, hunks.last().startLine)
    }

    @Test
    fun `packetThirtyFiles содержит ровно 30 файлов`() {
        val packet = StageFixtures.packetThirtyFiles()

        assertEquals(30, packet.files.size)
        assertTrue(packet.files.all { it.hunks.isNotEmpty() })
    }

    @Test
    fun `longFilePair содержит базу из 5000 строк и длинные строки`() {
        val pair = StageFixtures.longFilePair()

        assertEquals(5000, pair.base.lines().size)
        assertTrue(pair.base.lines().any { it.length > 120 }, "есть строки длиннее 120 символов")
        assertTrue(pair.changed.lines().any { it.length > 120 }, "изменённая версия тоже содержит длинные строки")
    }

    @Test
    fun `hunkи пакетов совпадают с результатом LineDiffEngine`() {
        val built = buildTwelveFiles()
        val engine = LineDiffEngine()

        built.packet.files.forEach { fileChange ->
            val scenario = built.scenarios.getValue(fileChange.path)
            val rebuilt = engine.diff(
                TextDiffInput(
                    oldPath = fileChange.previousPath ?: fileChange.path,
                    newPath = fileChange.path,
                    oldText = scenario.base,
                    newText = scenario.changed,
                ),
            )
            assertEquals(
                fileChange.hunks.map { it.id.value },
                rebuilt.hunks.map { it.id.value },
                "hunk IDs differ for ${fileChange.path}",
            )
            assertEquals(fileChange.hunks.size, rebuilt.hunks.size, "hunk count differs for ${fileChange.path}")
        }
    }

    @Test
    fun `регионы сценариев отделены не менее чем 8 строками`() {
        val built = buildTwelveFiles()
        built.regions.values.forEach { fileRegions ->
            val gaps = regionGaps(fileRegions)
            assertTrue(gaps.all { it >= MIN_GAP_BETWEEN_REGIONS }, "зазор $gaps меньше 8 строк")
        }
    }

    @Test
    fun `зазор 6 строк между правками сливает hunkи в LineDiffEngine`() {
        val base = (1..20).joinToString("\n") { "line $it" }
        val changed = buildString {
            appendLine("line 1 // changed")
            (2..7).forEach { appendLine("line $it") }
            appendLine("line 8 // changed")
            (9..20).forEach { appendLine("line $it") }
        }.trim()
        val diff = LineDiffEngine().diff(
            TextDiffInput(oldPath = "x", newPath = "x", oldText = base, newText = changed),
        )
        assertEquals(1, diff.hunks.size, "при зазоре 6 строк hunk'и должны сливаться")
    }

    @Test
    fun `ChangePacket переживает CBOR round-trip`() {
        val original = StageFixtures.packetTwelveFiles()
        val bytes = cbor.encodeToByteArray(ChangePacket.serializer(), original)
        val decoded = cbor.decodeFromByteArray(ChangePacket.serializer(), bytes)
        assertEquals(original, decoded)
    }

    @Test
    fun `сгенерированные CBOR-артефакты декодируются доменным сериализатором`() {
        val outDir = createTempDirectory("stage-cbor")
        StageFixtures.generateAll(outDir)

        listOf("twelve-files", "single-file", "thirty-files").forEach { name ->
            val file = File(outDir, "packets/$name.cbor")
            assertTrue(file.exists(), "$name.cbor должен существовать")
            val bytes = file.readBytes()
            val decoded = cbor.decodeFromByteArray(ChangePacket.serializer(), bytes)
            assertNotNull(decoded)
            assertEquals(1, decoded.revision)
        }
    }

    @Test
    fun `пакет имеет ожидаемые метаданные`() {
        val packet = StageFixtures.packetTwelveFiles()

        assertEquals("ai/fixture", packet.branch)
        assertEquals(1, packet.revision)
        assertEquals(40, packet.baseCommit?.length)
        assertEquals(40, packet.headCommit?.length)
        assertTrue(packet.files.flatMap { it.hunks }.all { it.lines.isNotEmpty() })
        assertTrue(packet.files.flatMap { it.hunks }.all { hunk -> hunk.lines.any { it.kind != LineKind.CONTEXT } })
    }

    private fun createTempDirectory(prefix: String): File {
        val dir = kotlin.io.path.createTempDirectory(prefix).toFile()
        dir.deleteOnExit()
        return dir
    }

    private data class RepoState(
        val commitMessages: List<String>,
        val headHash: String?,
        val status: StatusSummary,
    )

    private fun repoState(dir: File): RepoState {
        Git.open(dir).use { git ->
            return RepoState(
                commitMessages = commitMessages(git),
                headHash = headHash(git),
                status = statusSummary(git),
            )
        }
    }

    private data class StatusSummary(
        val modified: Int,
        val renamed: Int,
        val deleted: Int,
        val untracked: Int,
    )

    private fun statusSummary(git: Git): StatusSummary {
        val status = git.status().call()
        val renames = stagedRenames(git)
        return StatusSummary(
            modified = status.modified.size,
            renamed = renames.size,
            deleted = status.removed.size - renames.size,
            untracked = status.untracked.size,
        )
    }

    private fun stagedRenames(git: Git): Map<String, String> {
        val entries = git.diff().setCached(true).call()
        val detector = RenameDetector(git.repository)
        detector.renameScore = 50
        detector.addAll(entries)
        return detector.compute()
            .filter { it.changeType == DiffEntry.ChangeType.RENAME }
            .associate { it.oldPath to it.newPath }
    }

    private fun commitMessages(git: Git): List<String> =
        git.log().call().map { it.fullMessage }.toList()

    private fun headHash(git: Git): String? = git.repository.resolve(Constants.HEAD)?.name

    private fun regionGaps(regions: List<TextScenarios.Region>): List<Int> {
        val sorted = regions.sortedBy { it.offset }
        return sorted.zipWithNext { previous, current ->
            current.offset - (previous.offset + previous.length)
        }
    }

    private companion object {
        const val MIN_GAP_BETWEEN_REGIONS = 8
    }
}
