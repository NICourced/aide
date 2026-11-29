@file:OptIn(ExperimentalSerializationApi::class)

package dev.aide.fixtures

import dev.aide.domain.ChangePacket
import kotlinx.serialization.ExperimentalSerializationApi
import org.eclipse.jgit.api.Git
import java.io.File

/** Пара текстовых содержимых. */
data class FileTextPair(val base: String, val changed: String)

/** Публичный API генератора фикстур этапа. */
object StageFixtures {

    /** Seed, фиксированный для всего этапа. */
    const val STAGE_SEED: Long = 20_260_930L

    private const val LONG_FILE_LINES = 5000
    private const val LONG_FILE_REGION_START = 10
    private const val LONG_FILE_REGION_MIDDLE = 2500
    private const val LONG_FILE_REGION_END = 4990
    private const val LONG_LINE_INDEX_FIRST = 100
    private const val LONG_LINE_INDEX_MIDDLE = 2500
    private const val LONG_LINE_INDEX_NEAR_END = 4900
    private const val LONG_LINE_INDEX_LAST = 4999

    /** Пакет из 12 файлов, суммарно содержащий ровно 40 hunk'ов. */
    fun packetTwelveFiles(): ChangePacket = buildTwelveFiles().packet

    /** Пакет из одного файла с ровно 20 hunk'ами; касается первой и последней строк. */
    fun packetSingleFile(): ChangePacket = buildSingleFile().packet

    /**
     * Пара текстов (база/изменения) для пакета из одного файла с 20 hunk'ами.
     *
     * Полезна для сквозных тестов `ChangePacketAssembler`, которым нужен реальный git-дифф,
     * а не готовый пакет.
     */
    fun singleFilePair(): FileTextPair = buildSingleFile().let {
        val scenario = it.scenarios.values.single()
        FileTextPair(scenario.base, scenario.changed)
    }

    /** Пакет из 30 файлов по одному hunk'у. */
    fun packetThirtyFiles(): ChangePacket = buildThirtyFiles().packet

    /** Пара текстов: база ровно 5000 строк, изменённая версия с правками в начале/середине/конце. */
    fun longFilePair(): FileTextPair {
        // Каждый сценарий использует свой независимый StagePrng(STAGE_SEED),
        // поэтому longFilePair детерминирован сам по себе и не зависит от
        // предыдущих вызовов других функций.
        val prng = StagePrng(STAGE_SEED)
        val regions = listOf(
            TextScenarios.Region(LONG_FILE_REGION_START, TextScenarios.RegionKind.REPLACE),
            TextScenarios.Region(LONG_FILE_REGION_MIDDLE, TextScenarios.RegionKind.ADD),
            TextScenarios.Region(LONG_FILE_REGION_END, TextScenarios.RegionKind.REMOVE),
        )
        val longLines = setOf(
            LONG_LINE_INDEX_FIRST,
            LONG_LINE_INDEX_MIDDLE,
            LONG_LINE_INDEX_NEAR_END,
            LONG_LINE_INDEX_LAST,
        )
        val scenario = TextScenarios.generateFile(prng, LONG_FILE_LINES, regions, longLines)
        return FileTextPair(scenario.base, scenario.changed)
    }

    /**
     * Создаёт рабочий репозиторий-фикстуру с изменениями, переименованием и удалением.
     *
     * Возвращаемый `Git` открыт: вызывающий обязан закрыть его (`close()`/`use`).
     * Каталог обязан быть пустым: повторный вызов в тот же каталог накопит коммиты.
     */
    fun createWorkingRepo(root: File): Git = RepoFixture.createWorkingRepo(root)

    /**
     * Создаёт пустой репозиторий-фикстуру.
     *
     * Возвращаемый `Git` открыт: вызывающий обязан закрыть его (`close()`/`use`).
     */
    fun createEmptyRepo(root: File): Git = RepoFixture.createEmptyRepo(root)

    /**
     * Генерирует все артефакты фикстур в [outDir].
     *
     * Каталог полностью пересоздаётся: повторный запуск в тот же [outDir] удаляет
     * прежнее содержимое и строит его заново, поэтому запуск идемпотентен, а
     * передавать сюда каталог с чужим содержимым нельзя.
     */
    fun generateAll(outDir: File) {
        outDir.mkdirs()
        outDir.deleteRecursively()
        outDir.mkdirs()

        val packetsDir = File(outDir, "packets").apply { mkdirs() }
        writePacket(File(packetsDir, "twelve-files.cbor"), packetTwelveFiles())
        writePacket(File(packetsDir, "single-file.cbor"), packetSingleFile())
        writePacket(File(packetsDir, "thirty-files.cbor"), packetThirtyFiles())

        val longDir = File(outDir, "long-file").apply { mkdirs() }
        val longPair = longFilePair()
        File(longDir, "base.txt").writeText(longPair.base)
        File(longDir, "changed.txt").writeText(longPair.changed)

        val reposDir = File(outDir, "repos").apply { mkdirs() }
        val workingDir = File(reposDir, "working").apply { mkdirs() }
        val emptyDir = File(reposDir, "empty").apply { mkdirs() }
        createWorkingRepo(workingDir).close()
        createEmptyRepo(emptyDir).close()
    }
}
