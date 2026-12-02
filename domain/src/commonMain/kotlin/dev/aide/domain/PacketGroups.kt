package dev.aide.domain

/**
 * Группировка пакетов изменений по смыслу, источнику и статусу (T-1.27).
 *
 * Единственное место, определяющее, в какую группу попадает пакет для инбокса.
 */
const val FALLBACK_GROUP: String = "Прочее"

/** Режим группировки пакетов. */
enum class GroupingMode {
    /** По семантической метке агента с учётом ручных переопределений. */
    SEMANTIC,

    /** По источнику изменений ([ChangeSource]). */
    SOURCE,

    /** По статусу в очереди ревью ([PacketStatus]). */
    STATUS,
}

/**
 * Группа пакетов с одинаковым ключом группировки.
 *
 * @param name Имя группы; для [GroupingMode.SEMANTIC] — нормализованная метка или [FALLBACK_GROUP].
 * @param packets Пакеты группы в том порядке, в котором они шли во входе.
 */
data class PacketGroup(
    val name: String,
    val packets: List<ChangePacket>,
)

/**
 * Нормализует сырую метку группы.
 *
 * Правила детерминированы и не зависят от модели:
 * - обрезаются начальные и конечные пробелы;
 * - внутренние пробельные последовательности схлопываются в один пробел;
 * - результат не длиннее 40 символов;
 * - должен остаться хотя бы один буквенно-цифровой символ.
 *
 * Если правила нарушены, метка считается неуверенной и возвращается `null`.
 */
fun normalizeGroupLabel(raw: String?): String? {
    val collapsed = raw?.trim()?.replace(whitespaceRegex, " ")
    return when {
        collapsed.isNullOrBlank() -> null
        collapsed.length > GROUP_LABEL_MAX_LENGTH -> null
        collapsed.any { it.isLetterOrDigit() } -> collapsed
        else -> null
    }
}

private const val GROUP_LABEL_MAX_LENGTH: Int = 40
private val whitespaceRegex = Regex("\\s+")

/**
 * Группирует пакеты по выбранному режиму.
 *
 * При [GroupingMode.SEMANTIC] эффективная группа пакета:
 * `overrides[taskId] ?: semanticGroup ?: FALLBACK_GROUP`.
 * Переопределение пользователя сильнее предложения агента, а неуверенная модель
 * не уводит пакет в случайную группу.
 *
 * Для [GroupingMode.SOURCE] и [GroupingMode.STATUS] группировка идёт по имени
 * перечисления без учёта переопределений.
 *
 * Порядок детерминирован: группы отсортированы по имени, [FALLBACK_GROUP] — последней;
 * пакеты внутри группы сохраняют порядок входа.
 *
 * @param packets Пакеты для группировки.
 * @param overrides Карта переопределений: ключ — [TaskId.value], значение — нормализованная группа.
 * @param mode Режим группировки.
 */
fun groupPackets(
    packets: List<ChangePacket>,
    overrides: Map<String, String>,
    mode: GroupingMode,
): List<PacketGroup> {
    if (packets.isEmpty()) return emptyList()
    val byName = linkedMapOf<String, MutableList<ChangePacket>>()
    packets.forEach { packet ->
        val key = groupKey(packet, overrides, mode)
        byName.getOrPut(key) { mutableListOf() } += packet
    }
    val names = byName.keys.sortedWith(groupComparator())
    return names.map { name -> PacketGroup(name, byName.getValue(name)) }
}

private fun groupKey(packet: ChangePacket, overrides: Map<String, String>, mode: GroupingMode): String =
    when (mode) {
        GroupingMode.SEMANTIC -> overrides[packet.taskId.value]
            ?: packet.semanticGroup
            ?: FALLBACK_GROUP

        GroupingMode.SOURCE -> packet.source.name
        GroupingMode.STATUS -> packet.status.name
    }

private fun groupComparator(): Comparator<String> = compareBy<String> {
    if (it == FALLBACK_GROUP) 1 else 0
}.thenBy { it }
