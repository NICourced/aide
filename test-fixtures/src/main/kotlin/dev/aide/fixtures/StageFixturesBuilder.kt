package dev.aide.fixtures

import dev.aide.domain.ChangePacket
import dev.aide.domain.ChangeSource
import dev.aide.domain.PacketId
import dev.aide.domain.PacketStatus
import dev.aide.domain.RiskLevel
import dev.aide.domain.TaskId
import dev.aide.domain.TestState
import dev.aide.domain.TestStatus
import dev.aide.host.diff.LineDiffEngine
import dev.aide.host.diff.TextDiffInput
import kotlinx.datetime.Instant
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.encodeToByteArray
import java.io.File

internal const val FIXTURE_BRANCH = "ai/fixture"
internal const val FIXTURE_TASK_ID = "fixture-task"
internal val FIXTURE_CREATED_AT = Instant.parse("2026-09-30T12:00:00Z")

internal const val TWELVE_FILES_COUNT = 12
internal const val TWELVE_FILES_REGIONS = 40
internal const val TWELVE_FILES_BASE_LINES = 100

internal const val SINGLE_FILE_REGIONS = 20
internal const val SINGLE_FILE_BASE_LINES = 400

internal const val THIRTY_FILES_COUNT = 30
internal const val THIRTY_FILES_REGIONS = 30
internal const val THIRTY_FILES_BASE_LINES = 30

private const val PACKET_REVISION = 1
private const val COMMIT_HASH_LENGTH = 40

private const val FILE_NAME_SUFFIX_BOUND = 1000
private const val FILE_NAME_INDEX_WIDTH = 2
private const val FILE_NAME_INDEX_PAD = '0'

private const val MIN_REGION_GAP = 10
private const val REGION_END_MARGIN = 2
private const val REGION_KIND_COUNT = 3
private const val SINGLE_LINE = 1
private const val ADDED_LINES_BASE = 1
private const val ADDED_LINES_VARIATION = 2

/** Описание пакета фикстур: параметры, от которых зависит набор hunk'ов. */
internal data class PacketSpec(
    val name: String,
    val fileCount: Int,
    val totalRegions: Int,
    val baseLinesPerFile: Int,
    val pathPrefix: String,
    val fixedFileName: String? = null,
    val touchBoundaries: Boolean = false,
)

/**
 * Результат сборки пакета вместе со сценариями и регионами — нужен тестам
 * для перепроверки diff и зазоров.
 */
internal data class BuiltPacket(
    val packet: ChangePacket,
    val scenarios: Map<String, TextScenarios.Scenario>,
    val regions: Map<String, List<TextScenarios.Region>>,
)

@OptIn(ExperimentalSerializationApi::class)
internal fun writePacket(file: File, packet: ChangePacket) {
    val bytes = Cbor.encodeToByteArray(packet)
    file.writeBytes(bytes)
}

internal fun buildTwelveFiles(): BuiltPacket = buildPacket(
    seed = StageFixtures.STAGE_SEED,
    branch = FIXTURE_BRANCH,
    taskId = FIXTURE_TASK_ID,
    createdAt = FIXTURE_CREATED_AT,
    spec = PacketSpec(
        name = "twelve-files",
        fileCount = TWELVE_FILES_COUNT,
        totalRegions = TWELVE_FILES_REGIONS,
        baseLinesPerFile = TWELVE_FILES_BASE_LINES,
        pathPrefix = "feature",
    ),
)

internal fun buildSingleFile(): BuiltPacket = buildPacket(
    seed = StageFixtures.STAGE_SEED,
    branch = FIXTURE_BRANCH,
    taskId = FIXTURE_TASK_ID,
    createdAt = FIXTURE_CREATED_AT,
    spec = PacketSpec(
        name = "single-file",
        fileCount = 1,
        totalRegions = SINGLE_FILE_REGIONS,
        baseLinesPerFile = SINGLE_FILE_BASE_LINES,
        pathPrefix = "service",
        fixedFileName = "MegaService.kt",
        touchBoundaries = true,
    ),
)

internal fun buildThirtyFiles(): BuiltPacket = buildPacket(
    seed = StageFixtures.STAGE_SEED,
    branch = FIXTURE_BRANCH,
    taskId = FIXTURE_TASK_ID,
    createdAt = FIXTURE_CREATED_AT,
    spec = PacketSpec(
        name = "thirty-files",
        fileCount = THIRTY_FILES_COUNT,
        totalRegions = THIRTY_FILES_REGIONS,
        baseLinesPerFile = THIRTY_FILES_BASE_LINES,
        pathPrefix = "utility",
    ),
)

internal fun buildPacket(
    seed: Long,
    branch: String,
    taskId: String,
    createdAt: Instant,
    spec: PacketSpec,
): BuiltPacket {
    val prng = StagePrng(seed)
    val regionsPerFile = distributeRegions(spec.totalRegions, spec.fileCount)
    val engine = LineDiffEngine()
    val scenarios = mutableMapOf<String, TextScenarios.Scenario>()
    val regions = mutableMapOf<String, List<TextScenarios.Region>>()
    val files = (0 until spec.fileCount).map { index ->
        val fileName = spec.fixedFileName ?: fileNameFor(prng, index, spec.pathPrefix)
        val fileRegions = makeRegions(
            count = regionsPerFile[index],
            baseLines = spec.baseLinesPerFile,
            fileIndex = index,
            touchBoundaries = spec.touchBoundaries && index == 0,
        )
        val scenario = TextScenarios.generateFile(prng, spec.baseLinesPerFile, fileRegions)
        scenarios[fileName] = scenario
        regions[fileName] = fileRegions
        engine.diff(
            TextDiffInput(
                oldPath = fileName,
                newPath = fileName,
                oldText = scenario.base,
                newText = scenario.changed,
            ),
        )
    }
    val packet = ChangePacket(
        id = PacketId("fixture-${spec.name}"),
        taskId = TaskId(taskId),
        revision = PACKET_REVISION,
        title = "Fixture ${spec.name}",
        summary = "Сгенерированный пакет фикстур этапа",
        files = files,
        risk = RiskLevel.NORMAL,
        tests = TestStatus(TestState.NOT_RUN),
        source = ChangeSource.AGENT,
        status = PacketStatus.AWAITING_REVIEW,
        branch = branch,
        snapshotRef = null,
        baseCommit = prng.nextHex(COMMIT_HASH_LENGTH),
        headCommit = prng.nextHex(COMMIT_HASH_LENGTH),
        createdAt = createdAt,
    )
    return BuiltPacket(packet, scenarios, regions)
}

private fun fileNameFor(prng: StagePrng, index: Int, prefix: String): String {
    val suffix = prng.nextInt(FILE_NAME_SUFFIX_BOUND)
    val number = (index + 1).toString().padStart(FILE_NAME_INDEX_WIDTH, FILE_NAME_INDEX_PAD)
    return "$prefix/$number-module$suffix.kt"
}

private fun distributeRegions(total: Int, files: Int): List<Int> {
    val base = total / files
    val remainder = total % files
    return List(files) { index -> if (index < remainder) base + 1 else base }
}

private fun makeRegions(
    count: Int,
    baseLines: Int,
    fileIndex: Int,
    touchBoundaries: Boolean,
): List<TextScenarios.Region> {
    if (count == 0) return emptyList()
    val innerCount = if (touchBoundaries) count - 2 else count
    require(innerCount >= 0) { "для touchBoundaries нужно хотя бы 2 региона" }
    val innerSpacing = if (innerCount > 0) baseLines / (innerCount + 1) else baseLines
    require(innerSpacing >= MIN_REGION_GAP || innerCount == 0) {
        "недостаточно строк для $count изолированных регионов"
    }
    val inner = (0 until innerCount).map { regionIndex ->
        val offset = (regionIndex + 1) * innerSpacing
        regionAt(fileIndex, regionIndex, offset, baseLines)
    }
    return if (touchBoundaries) {
        listOf(
            TextScenarios.Region(0, TextScenarios.RegionKind.REPLACE),
        ) + inner + listOf(
            TextScenarios.Region(baseLines - 1, TextScenarios.RegionKind.REPLACE),
        )
    } else {
        inner
    }
}

private fun regionAt(
    fileIndex: Int,
    regionIndex: Int,
    offset: Int,
    baseLines: Int,
): TextScenarios.Region {
    val kind = TextScenarios.RegionKind.entries[(fileIndex + regionIndex) % REGION_KIND_COUNT]
    val length = if (kind == TextScenarios.RegionKind.ADD) {
        ADDED_LINES_BASE + (regionIndex % ADDED_LINES_VARIATION)
    } else {
        SINGLE_LINE
    }
    return TextScenarios.Region(offset.coerceAtMost(baseLines - REGION_END_MARGIN), kind, length)
}
