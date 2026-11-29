package dev.aide.fixtures

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.PersonIdent
import java.io.File
import java.util.Date
import java.util.TimeZone

/**
 * Создание JGit-репозиториев-фикстур с фиксированным автором и датами.
 *
 * Фиксация времени и автора делает хеши коммитов стабильными между запусками.
 */
object RepoFixture {

    private const val AUTHOR_NAME = "Aide Fixture"
    private const val AUTHOR_EMAIL = "fixture@aide.dev"

    // 2026-09-30T12:00:00Z и 2026-09-30T13:00:00Z
    private const val FIRST_COMMIT_MILLIS = 1759200000000L
    private const val SECOND_COMMIT_MILLIS = 1759203600000L
    private val UTC = TimeZone.getTimeZone("UTC")

    /** Создаёт пустой репозиторий (только init). */
    fun createEmptyRepo(root: File): Git {
        root.mkdirs()
        return Git.init().setDirectory(root).call()
    }

    /**
     * Создаёт рабочий репозиторий с двумя коммитами и изменениями в дереве.
     *
     * Возвращаемый `Git` открыт: вызывающий обязан закрыть его (`close()`/`use`),
     * иначе на Windows дескрипторы мешают удалению каталога. Каталог [root]
     * обязан быть пустым: повторный вызов в тот же каталог накопит коммиты.
     */
    fun createWorkingRepo(root: File): Git {
        root.mkdirs()
        val git = Git.init().setDirectory(root).call()

        val file1 = File(root, "README.md")
        val file2 = File(root, "src/Main.kt")
        val file3 = File(root, "src/Util.kt")
        val file4 = File(root, "config.properties")

        file2.parentFile?.mkdirs()

        file1.writeText("# Fixture project\n")
        file2.writeText("package fixture\n\nfun main() = println(\"hello\")\n")
        file3.writeText("package fixture\n\nfun util() = 42\n")

        commit(git, "initial", FIRST_COMMIT_MILLIS)

        file4.writeText("app.name=fixture\n")
        file2.appendText("fun extra() = 1\n")
        commit(git, "add config", SECOND_COMMIT_MILLIS)

        // Рабочее дерево после двух коммитов:
        // 1. изменён отслеживаемый файл (не в индексе)
        file1.writeText("# Fixture project (modified)\n")

        // 2. staged rename
        val renamed = File(root, "src/MainRenamed.kt")
        check(file2.renameTo(renamed)) { "не удалось переименовать файл" }
        git.rm().addFilepattern("src/Main.kt").call()
        git.add().addFilepattern("src/MainRenamed.kt").call()

        // 3. staged delete
        git.rm().addFilepattern("src/Util.kt").call()

        // 4. неотслеживаемый файл
        File(root, "untracked.txt").writeText("untracked content\n")

        return git
    }

    private fun commit(git: Git, message: String, dateMillis: Long) {
        val ident = PersonIdent(AUTHOR_NAME, AUTHOR_EMAIL, Date(dateMillis), UTC)
        git.add().addFilepattern(".").call()
        git.commit()
            .setMessage(message)
            .setAuthor(ident)
            .setCommitter(ident)
            .call()
    }
}
