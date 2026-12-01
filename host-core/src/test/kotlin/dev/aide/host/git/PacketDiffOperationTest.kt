package dev.aide.host.git

import dev.aide.host.diff.TextDiffInput
import dev.aide.host.workspace.TempRepoFixture
import dev.aide.protocol.ProtocolError
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Чтение diff'а между базовой и задачной ветками для сборки пакета изменений (T-1.24).
 *
 * Проверка идёт на реальном git-репозитории: merge-base, деревья коммитов и чтение blob'ов
 * — это не то, что можно проверить на моках, не повторив реализацию.
 */
class PacketDiffOperationTest {

    private val repo = TempRepoFixture()

    @AfterTest
    fun tearDown() {
        repo.close()
    }

    @Test
    fun `changeSet содержит merge-base и HEAD задачной ветки`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        val masterHead = GitCliFixture.headHash(root)

        GitCliFixture.run(listOf("git", "checkout", "-b", "ai/task"), root)
        root.resolve("src/Login.kt").writeText("fun login(token: String) = Unit\n")
        GitCliFixture.run(listOf("git", "add", "src/Login.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "правка в ветке задачи"), root)
        val taskHead = GitCliFixture.headHash(root)

        val jgit = JGitRepository.open(root)
        jgit.use {
            val changeSet = it.changeSets.read("master", "ai/task")

            assertEquals(masterHead, changeSet.baseCommit, "baseCommit — merge-base с master")
            assertEquals(taskHead, changeSet.headCommit, "headCommit — HEAD задачной ветки")
            assertEquals(1, changeSet.files.size, "один файл изменился")
        }
    }

    @Test
    fun `changeSet включает переименованный файл`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        GitCliFixture.run(listOf("git", "checkout", "-b", "ai/task"), root)
        GitCliFixture.run(listOf("git", "mv", "src/Login.kt", "src/Auth.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "переименование"), root)

        JGitRepository.open(root).use {
            val changeSet = it.changeSets.read("master", "ai/task")

            assertEquals(1, changeSet.files.size)
            val input = changeSet.files.single()
            assertEquals("src/Auth.kt", input.newPath)
            assertEquals("src/Login.kt", input.oldPath)
        }
    }

    @Test
    fun `readContext читает строки из blob'а закреплённого коммита`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        val masterHead = GitCliFixture.headHash(root)

        JGitRepository.open(root).use {
            val lines = it.changeSets.readContext(masterHead, "src/Login.kt", startLine = 1, lineCount = 2)

            assertEquals(1, lines.size)
            assertEquals(1, lines.single().number)
            assertEquals("fun login() = Unit", lines.single().text)
        }
    }

    @Test
    fun `readContext возвращает пустой список за пределами файла`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        val masterHead = GitCliFixture.headHash(root)

        JGitRepository.open(root).use {
            val lines = it.changeSets.readContext(masterHead, "src/Login.kt", startLine = 10, lineCount = 5)

            assertTrue(lines.isEmpty())
        }
    }

    @Test
    fun `read отклоняет файл с невалидным UTF-8`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        GitCliFixture.run(listOf("git", "checkout", "-b", "ai/task"), root)
        root.resolve("bad.txt").writeBytes(byteArrayOf(0xFF.toByte()))
        GitCliFixture.run(listOf("git", "add", "bad.txt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "невалидный UTF-8"), root)

        JGitRepository.open(root).use {
            val error = assertFailsWith<GitAccessException> {
                it.changeSets.read("master", "ai/task")
            }
            assertIs<ProtocolError.Internal>(error.error)
            assertEquals("файл не в UTF-8", (error.error as ProtocolError.Internal).message)
        }
    }

    @Test
    fun `read включает добавленный файл`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        GitCliFixture.run(listOf("git", "checkout", "-b", "ai/task"), root)
        root.resolve("src/Added.kt").writeText("class Added\n")
        GitCliFixture.run(listOf("git", "add", "src/Added.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "добавление"), root)

        JGitRepository.open(root).use {
            val changeSet = it.changeSets.read("master", "ai/task")

            val input = changeSet.files.single { file -> file.newPath == "src/Added.kt" }
            assertEquals(null, input.oldText)
            assertEquals("class Added\n", input.newText)
        }
    }

    @Test
    fun `read включает удалённый файл`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        GitCliFixture.run(listOf("git", "checkout", "-b", "ai/task"), root)
        GitCliFixture.run(listOf("git", "rm", "-f", "src/Login.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "удаление"), root)

        JGitRepository.open(root).use {
            val changeSet = it.changeSets.read("master", "ai/task")

            val input = changeSet.files.single { file -> file.newPath == "src/Login.kt" }
            assertEquals("fun login() = Unit\n", input.oldText)
            assertEquals(null, input.newText)
        }
    }

    @Test
    fun `read отклоняет бинарный файл`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        GitCliFixture.run(listOf("git", "checkout", "-b", "ai/task"), root)
        root.resolve("logo.bin").writeBytes(byteArrayOf(0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x00, 0x00, 0x0A))
        GitCliFixture.run(listOf("git", "add", "logo.bin"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "бинарный файл"), root)

        JGitRepository.open(root).use {
            val error = assertFailsWith<GitAccessException> {
                it.changeSets.read("master", "ai/task")
            }
            assertIs<ProtocolError.Internal>(error.error)
            assertEquals("бинарные файлы в пакете не поддерживаются", (error.error as ProtocolError.Internal).message)
        }
    }

    @Test
    fun `read отклоняет файл больше лимита`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        GitCliFixture.run(listOf("git", "checkout", "-b", "ai/task"), root)
        root.resolve("huge.txt").writeText("x".repeat(512 * 1024 + 1))
        GitCliFixture.run(listOf("git", "add", "huge.txt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "большой файл"), root)

        JGitRepository.open(root).use {
            val error = assertFailsWith<GitAccessException> {
                it.changeSets.read("master", "ai/task")
            }
            assertIs<ProtocolError.Internal>(error.error)
            assertTrue((error.error as ProtocolError.Internal).message.startsWith("файл превышает лимит"))
        }
    }

    @Test
    fun `readContext отклоняет невалидный диапазон`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        val masterHead = GitCliFixture.headHash(root)

        JGitRepository.open(root).use {
            assertFailsWith<GitAccessException> {
                it.changeSets.readContext(masterHead, "src/Login.kt", startLine = 0, lineCount = 1)
            }
            assertFailsWith<GitAccessException> {
                it.changeSets.readContext(masterHead, "src/Login.kt", startLine = 1, lineCount = 201)
            }
        }
    }

    @Test
    fun `readContext отклоняет файл с невалидным UTF-8`() {
        val root = repo.root
        GitCliFixture.createRepo(root)
        root.resolve("bad.txt").writeBytes(byteArrayOf(0xFF.toByte()))
        GitCliFixture.run(listOf("git", "add", "bad.txt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "невалидный UTF-8"), root)
        val head = GitCliFixture.headHash(root)

        JGitRepository.open(root).use {
            val error = assertFailsWith<GitAccessException> {
                it.changeSets.readContext(head, "bad.txt", startLine = 1, lineCount = 1)
            }
            assertIs<ProtocolError.Internal>(error.error)
            assertEquals("файл не в UTF-8", (error.error as ProtocolError.Internal).message)
        }
    }

    @Test
    fun `read игнорирует изменение mode без изменения содержимого`() {
        val root = repo.root
        GitCliFixture.createEmptyRepo(root)
        root.resolve("src/Login.kt").writeText("fun login() = Unit\n")
        GitCliFixture.run(listOf("git", "add", "src/Login.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "исходный файл"), root)

        GitCliFixture.run(listOf("git", "checkout", "-b", "ai/task"), root)
        root.resolve("src/Login.kt").toFile().setExecutable(true)
        GitCliFixture.run(listOf("git", "add", "src/Login.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "изменение прав"), root)

        JGitRepository.open(root).use {
            val changeSet = it.changeSets.read("master", "ai/task")

            assertEquals(0, changeSet.files.size, "mode-change без изменения содержимого не попадает в пакет")
        }
    }

    @Test
    fun `trackedSources отдаёт только исходники поддержанных расширений`() {
        val root = Files.createTempDirectory("aide-tracked-")
        try {
            GitCliFixture.createEmptyRepo(root)
            root.resolve("src/Login.kt").apply { parent?.createDirectories() }.writeText("class Login\n")
            root.resolve("src/Auth.java").writeText("class Auth {}\n")
            root.resolve("src/App.ts").writeText("export const app = 1\n")
            root.resolve("lib/x.dart").apply { parent?.createDirectories() }.writeText("class X {}\n")
            root.resolve("docs/readme.md").apply { parent?.createDirectories() }.writeText("# readme\n")
            root.resolve("binary.bin").writeBytes(byteArrayOf(0x00, 0x01, 0x02))
            GitCliFixture.run(listOf("git", "add", "."), root)
            GitCliFixture.run(listOf("git", "commit", "-m", "исходники"), root)
            val head = GitCliFixture.headHash(root)

            JGitRepository.open(root).use {
                val sources = it.changeSets.trackedSources(head)

                assertEquals(setOf("src/Login.kt", "src/Auth.java", "src/App.ts", "lib/x.dart"), sources.keys)
                assertTrue("docs/readme.md" !in sources, "md не входит в исходники")
                assertTrue("binary.bin" !in sources, "bin не входит в исходники")
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `trackedSources уважает предел размера`() {
        val root = Files.createTempDirectory("aide-tracked-")
        try {
            GitCliFixture.createEmptyRepo(root)
            root.resolve("huge.kt").writeText("x".repeat(128 * 1024 + 1))
            root.resolve("small.kt").writeText("class Small\n")
            GitCliFixture.run(listOf("git", "add", "."), root)
            GitCliFixture.run(listOf("git", "commit", "-m", "размер"), root)
            val head = GitCliFixture.headHash(root)

            JGitRepository.open(root).use {
                val sources = it.changeSets.trackedSources(head)

                assertTrue("huge.kt" !in sources, "файл больше 128 КиБ исключён")
                assertEquals("class Small\n", sources["small.kt"])
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `trackedSources читает из коммита а не из рабочего дерева`() {
        val root = Files.createTempDirectory("aide-tracked-")
        try {
            GitCliFixture.createEmptyRepo(root)
            root.resolve("src/Login.kt").apply { parent?.createDirectories() }.writeText("class Login\n")
            GitCliFixture.run(listOf("git", "add", "."), root)
            GitCliFixture.run(listOf("git", "commit", "-m", "коммит"), root)
            val head = GitCliFixture.headHash(root)
            root.resolve("src/Login.kt").writeText("class Modified\n")

            JGitRepository.open(root).use {
                val sources = it.changeSets.trackedSources(head)

                assertEquals("class Login\n", sources["src/Login.kt"], "содержимое из коммита, не из дерева")
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
