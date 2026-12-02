package dev.aide.host.git

import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Мерж ветки задачи в базовую (T-1.20). */
class MergeOperationTest {

    private val tempDirs = mutableListOf<Path>()

    @AfterTest
    fun tearDown() {
        tempDirs.forEach { it.toFile().deleteRecursively() }
    }

    @Test
    fun `мерж ветки задачи создаёт merge-коммит и сохраняет ветку задачи`() {
        val root = tempRepoWithTaskBranch()
        val baseHeadBefore = GitCliFixture.headHash(root)
        val taskHeadBefore = GitCliFixture.hashOf(root, "refs/heads/$TASK_BRANCH")

        JGitRepository.open(root).use { repository ->
            val outcome = assertIs<MergeOutcome.Merged>(
                repository.merges.merge(TASK_BRANCH, "master", MERGE_MESSAGE),
            )

            assertEquals("master", GitCliFixture.currentBranch(root), "остались на базовой ветке")
            assertEquals(outcome.mergeCommit, GitCliFixture.headHash(root), "HEAD — merge-коммит")
            assertEquals(
                listOf(baseHeadBefore, taskHeadBefore),
                GitCliFixture.run(listOf("git", "rev-list", "--parents", "-n", "1", "HEAD"), root)
                    .output.trim().split(Regex("\\s+"))
                    .drop(1),
                "merge-коммит имеет двух родителей: базу и ветку задачи",
            )
            assertEquals(
                taskHeadBefore,
                GitCliFixture.hashOf(root, "refs/heads/$TASK_BRANCH"),
                "ветка задачи не тронута",
            )
            assertTrue(GitCliFixture.porcelainLines(root).isEmpty(), "дерево чистое после мержа")
            assertEquals(MERGE_MESSAGE, GitCliFixture.logField(root, "%s", 1).single(), "сообщение мержа")
        }
    }

    @Test
    fun `конфликт мержа отклоняется и откатывает дерево к пред-мержевому HEAD`() {
        val root = tempRepoWithTaskBranch()
        root.resolve("src/Login.kt").writeText("fun login() = \"master conflict\"\n")
        GitCliFixture.run(listOf("git", "add", "src/Login.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "база трогает Login"), root)
        GitCliFixture.run(listOf("git", "checkout", TASK_BRANCH), root)
        root.resolve("src/Login.kt").writeText("fun login() = \"task conflict\"\n")
        GitCliFixture.run(listOf("git", "add", "src/Login.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "задача трогает Login"), root)
        GitCliFixture.run(listOf("git", "checkout", "master"), root)
        val headBefore = GitCliFixture.headHash(root)

        JGitRepository.open(root).use { repository ->
            val outcome = assertIs<MergeOutcome.Conflicted>(
                repository.merges.merge(TASK_BRANCH, "master", MERGE_MESSAGE),
            )

            assertEquals(listOf("src/Login.kt"), outcome.paths, "конфликтный путь")
            assertEquals(headBefore, GitCliFixture.headHash(root), "HEAD базы не сдвинулся")
            assertTrue(GitCliFixture.porcelainLines(root).isEmpty(), "дерево чистое после отката")
        }
    }

    @Test
    fun `грязное дерево отклоняет мерж до его начала`() {
        val root = GitCliFixture.createRepo(tempDir("aide-git-"))
        JGitRepository.open(root).use { repository ->
            val headBefore = GitCliFixture.headHash(root)

            val outcome = assertIs<MergeOutcome.Refused>(
                repository.merges.merge(TASK_BRANCH, "master", MERGE_MESSAGE),
            )

            assertEquals(MergeRefusal.DIRTY_TREE, outcome.reason)
            assertEquals(headBefore, GitCliFixture.headHash(root), "HEAD не сдвинулся")
            assertEquals(
                listOf(" M src/Login.kt", "?? src/New.kt"),
                GitCliFixture.porcelainLines(root),
                "правки пользователя на месте",
            )
        }
    }

    @Test
    fun `HEAD не на базовой ветке отклоняет мерж`() {
        val root = tempRepoWithTaskBranch()
        GitCliFixture.run(listOf("git", "checkout", TASK_BRANCH), root)

        JGitRepository.open(root).use { repository ->
            val outcome = assertIs<MergeOutcome.Refused>(
                repository.merges.merge(TASK_BRANCH, "master", MERGE_MESSAGE),
            )

            assertEquals(MergeRefusal.HEAD_NOT_BASE, outcome.reason)
            assertEquals(TASK_BRANCH, GitCliFixture.currentBranch(root), "остались на ветке задачи")
        }
    }

    @Test
    fun `неизвестная ветка задачи отклоняет мерж`() {
        val root = GitCliFixture.createRepo(tempDir("aide-git-"))
        GitCliFixture.run(listOf("git", "add", "-A"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "правки приняты"), root)

        JGitRepository.open(root).use { repository ->
            val outcome = assertIs<MergeOutcome.Refused>(
                repository.merges.merge("ai/unknown", "master", MERGE_MESSAGE),
            )

            assertEquals(MergeRefusal.UNKNOWN_BRANCH, outcome.reason)
        }
    }

    @Test
    fun `повторный мерж уже включённой ветки даёт AlreadyUpToDate`() {
        val root = tempRepoWithTaskBranch()
        GitCliFixture.run(listOf("git", "merge", "--no-ff", "-m", MERGE_MESSAGE, TASK_BRANCH), root)
        val headAfterMerge = GitCliFixture.headHash(root)

        JGitRepository.open(root).use { repository ->
            val outcome = assertIs<MergeOutcome.AlreadyUpToDate>(
                repository.merges.merge(TASK_BRANCH, "master", MERGE_MESSAGE),
            )

            assertEquals(headAfterMerge, outcome.head, "HEAD не изменился")
        }
    }

    /** Репозиторий master с веткой задачи, ушедшей вперёд одним коммитом. */
    private fun tempRepoWithTaskBranch(): Path {
        val root = GitCliFixture.createRepo(tempDir("aide-git-"))
        GitCliFixture.run(listOf("git", "add", "-A"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "правки приняты"), root)
        GitCliFixture.run(listOf("git", "checkout", "-b", TASK_BRANCH), root)
        root.resolve("src/Task.kt").writeText("class Task\n")
        GitCliFixture.run(listOf("git", "add", "src/Task.kt"), root)
        GitCliFixture.run(listOf("git", "commit", "-m", "шаг задачи"), root)
        GitCliFixture.run(listOf("git", "checkout", "master"), root)
        return root
    }

    private fun tempDir(prefix: String): Path {
        val dir = java.nio.file.Files.createTempDirectory(prefix)
        tempDirs.add(dir)
        return dir
    }

    private companion object {
        const val TASK_BRANCH = "ai/t-1"
        const val MERGE_MESSAGE = "Принят пакет: тестовый пакет"
    }
}
