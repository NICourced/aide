package dev.aide.fixtures

/**
 * Построение пар «база/изменённая версия» для сценариев фикстур этапа.
 *
 * Каждый сценарий — список изолированных регионов правок. Между регионами
 * не менее 8 неизменённых строк, поэтому [dev.aide.host.diff.LineDiffEngine]
 * с контекстом 3 даёт ровно один hunk на регион.
 */
object TextScenarios {

    /** Пара текстов для одного файла. */
    data class Scenario(val base: String, val changed: String)

    /** Вид региона правки. */
    enum class RegionKind { REPLACE, ADD, REMOVE }

    /** Один регион правки: начинается с [offset] в базе, занимает [length] строк. */
    data class Region(val offset: Int, val kind: RegionKind, val length: Int = 1)

    /** Словарь для генерации содержимого строк. */
    private val WORDS = listOf(
        "alpha", "beta", "gamma", "delta", "epsilon", "zeta", "eta", "theta",
        "iota", "kappa", "lambda", "mu", "nu", "xi", "omicron", "pi",
        "rho", "sigma", "tau", "upsilon", "phi", "chi", "psi", "omega",
    )

    private const val LONG_STRING_MIN_LENGTH = 130
    private const val VALUE_RANGE = 10_000
    private const val IDENTIFIER_RANGE = 1_000_000

    /**
     * Генерирует текстовую пару для файла.
     *
     * @param baseLines общее число строк в базовой версии
     * @param regions список регионов правок; offset — 0-based строка в базе
     */
    fun generateFile(
        prng: StagePrng,
        baseLines: Int,
        regions: List<Region>,
        longLineIndices: Set<Int> = emptySet(),
    ): Scenario {
        val base = (0 until baseLines).map { index ->
            generateBaseLine(prng, longLineIndices.contains(index))
        }
        val changed = applyRegions(base, regions, prng)
        return Scenario(base = base.joinToString("\n"), changed = changed.joinToString("\n"))
    }

    private fun generateBaseLine(prng: StagePrng, long: Boolean): String {
        val word = nextWord(prng)
        val id = nextIdentifier(prng)
        val value = prng.nextInt(VALUE_RANGE)
        val line = "$word $id = $value"
        return if (long) {
            "$line ${generateLongSuffix(prng)}"
        } else {
            line
        }
    }

    private fun generateLongSuffix(prng: StagePrng): String {
        val builder = StringBuilder()
        while (builder.length < LONG_STRING_MIN_LENGTH) {
            builder.append(nextWord(prng))
            builder.append(nextIdentifier(prng))
        }
        return builder.toString()
    }

    private fun nextWord(prng: StagePrng): String = WORDS[prng.nextInt(WORDS.size)]

    private fun nextIdentifier(prng: StagePrng): String = "x${prng.nextInt(IDENTIFIER_RANGE)}"

    private fun generateChangedLine(prng: StagePrng): String {
        val word = nextWord(prng)
        val id = nextIdentifier(prng)
        val value = prng.nextInt(VALUE_RANGE)
        return "$word $id = $value // changed"
    }

    private fun applyRegions(base: List<String>, regions: List<Region>, prng: StagePrng): List<String> {
        val result = base.toMutableList()
        // Применяем с конца, чтобы офсеты не сдвигались.
        regions.sortedByDescending { it.offset }.forEach { region ->
            when (region.kind) {
                RegionKind.REPLACE -> {
                    repeat(region.length) { offset ->
                        val target = region.offset + offset
                        result[target] = generateChangedLine(prng)
                    }
                }
                RegionKind.ADD -> {
                    repeat(region.length) {
                        result.add(region.offset + 1, generateChangedLine(prng))
                    }
                }
                RegionKind.REMOVE -> {
                    repeat(region.length) {
                        result.removeAt(region.offset)
                    }
                }
            }
        }
        return result
    }
}
