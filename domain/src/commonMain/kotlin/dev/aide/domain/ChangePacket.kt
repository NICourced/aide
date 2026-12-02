package dev.aide.domain

import kotlinx.datetime.Instant
import kotlinx.serialization.Serializable

/** Пакет изменений — единица ревью, соответствует одной задаче (§ 4). */
@Serializable
data class ChangePacket(
    /** Идентификатор пакета. */
    val id: PacketId,
    /** Задача, результатом которой стал пакет. */
    val taskId: TaskId,
    /** Ревизия пакета; доработка создаёт новую ревизию, прежняя остаётся в истории (инвариант 2 § 4.1). */
    val revision: Int,
    /** Название пакета для карточки инбокса. */
    val title: String,
    /** Краткое объяснение от агента целиком по пакету (FR-INBOX-3). */
    val summary: String,
    /** Изменения по файлам. */
    val files: List<FileChange>,
    /** Уровень риска пакета; не ниже максимального риска его hunk'ов (инвариант 5 § 4.1). */
    val risk: RiskLevel,
    /** Результат тестов и линтера (FR-DIFF-17). */
    val tests: TestStatus,
    /** Кто источник изменений. */
    val source: ChangeSource,
    /** Состояние пакета в очереди ревью. */
    val status: PacketStatus,
    /** Ветка задачи, из которой собран пакет. */
    val branch: String,
    /** Снапшот, к которому можно откатить пакет; null, если снапшот ещё не поставлен. */
    val snapshotRef: SnapshotRef? = null,
    /** Базовый коммит пакета: merge-base задачи, от которого считается diff (T-1.24). */
    val baseCommit: String? = null,
    /** HEAD коммит ветки задачи на момент сборки пакета (T-1.24). */
    val headCommit: String? = null,
    /** Нормализованная семантическая группа, предложенная агентом (T-1.27); null — не классифицировано. */
    val semanticGroup: String? = null,
    /** Момент сборки пакета. */
    val createdAt: Instant,
) {
    init {
        // Валидация в конструкторе, а не в вызывающем коде: инварианты 1 и 5 § 4.1
        // нельзя обойти, разобрав пакет из CBOR — десериализатор зовёт конструктор.
        validatePacket(files, risk)
    }
}

/** Суммарно добавленные строки по всем файлам — то, что карточка показывает как `+N`. */
val ChangePacket.addedLines: Int get() = files.sumOf { it.addedLines }

/** Суммарно удалённые строки по всем файлам — то, что карточка показывает как `-M`. */
val ChangePacket.removedLines: Int get() = files.sumOf { it.removedLines }

/** Неизменённые строки, скрытые между видимыми участками diff. */
@Serializable
data class ContextGap(
    /** Первая скрытая строка старой версии, 1-based. */
    val oldStartLine: Int,
    /** Первая скрытая строка новой версии, 1-based. */
    val newStartLine: Int,
    /** Точное число скрытых строк; больше нуля. */
    val lineCount: Int,
)

/** Изменения одного файла внутри пакета (§ 4). */
@Serializable
data class FileChange(
    /** Путь относительно корня воркспейса. */
    val path: String,
    /** Что произошло с файлом. */
    val changeKind: FileChangeKind,
    /** Блоки изменений файла. */
    val hunks: List<Hunk>,
    /** Неизменённые промежутки между видимыми hunk'ами. */
    val contextGaps: List<ContextGap> = emptyList(),
    /** Добавленные строки в этом файле. */
    val addedLines: Int,
    /** Удалённые строки в этом файле. */
    val removedLines: Int,
    /** Прежний путь; заполнен только при [changeKind] = [FileChangeKind.RENAMED]. */
    val previousPath: String? = null,
)

/** Риск изменения, который можно определить по смыслу блока (FR-DIFF-15). */
@Serializable
enum class HunkRisk {
    /** Изменение затрагивает публичный API: протокол, схемы, экспортируемые интерфейсы. */
    PUBLIC_API,
    /** Изменение затрагивает схему базы данных: миграции, таблицы. */
    DATABASE_SCHEMA,
    /** Изменение меняет поведение по умолчанию: не определяется по пути, только подсказка модели. */
    DEFAULT_BEHAVIOR,
    /** Изменение затрагивает права доступа или секреты. */
    PERMISSIONS,
}

/** Объяснение агента конкретного блока изменений: что изменено и зачем (FR-DIFF-14). */
@Serializable
data class HunkExplanation(
    /** Что именно изменено в блоке. */
    val what: String,
    /** Зачем (мотивация / цель) изменение сделано. */
    val why: String,
    /** Риски блока: детерминированные по пути и подсказки модели (FR-DIFF-15). */
    val risks: List<HunkRisk> = emptyList(),
    /** Файлы проекта, которые импортируют изменённый файл (FR-DIFF-16). */
    val relatedFiles: List<String> = emptyList(),
)

/** Один связанный блок изменений — единица показа и решения на мобильном экране (§ 4). */
@Serializable
data class Hunk(
    /** Идентификатор блока. */
    val id: HunkId,
    /** Путь файла, к которому относится блок. */
    val filePath: String,
    /** Номер первой строки в исходном файле. */
    val startLine: Int,
    /** Что произошло с блоком. */
    val kind: HunkKind,
    /** Риск блока; определяет, попадает ли он в «Принять всё безопасное» (FR-INBOX-10). */
    val risk: RiskLevel,
    /** Строки блока в порядке следования. */
    val lines: List<HunkLine>,
    /** Объяснение агента по блоку; null — объяснение не построено (FR-DIFF-18). */
    val explanation: HunkExplanation? = null,
)

/** Полуинтервал изменённого текста в индексах строки: [start, endExclusive). */
@Serializable
data class TextRange(
    /** Индекс первого изменённого символа (включительно). */
    val start: Int,
    /** Индекс за последним изменённым символом (не включительно). */
    val endExclusive: Int,
)

/** Одна строка внутри блока. */
@Serializable
data class HunkLine(
    /** Роль строки: контекст, добавленная или удалённая. */
    val kind: LineKind,
    /** Номер строки в исходном файле; null для добавленных строк. */
    val oldNumber: Int? = null,
    /** Номер строки в новом файле; null для удалённых строк. */
    val newNumber: Int? = null,
    /** Текст строки без diff-префикса. */
    val text: String,
    /** Изменённые фрагменты строки; пусто для контекста и старых записей без word-diff. */
    val changedRanges: List<TextRange> = emptyList(),
)

/** Итог прогона тестов и линтера по пакету. */
@Serializable
data class TestStatus(
    /** Итог последнего прогона. */
    val state: TestState,
    /** Имена упавших тестов; пусто, если падений нет. */
    val failed: List<String> = emptyList(),
    /** Число замечаний линтера. */
    val lintFindings: Int = 0,
)
