package dev.aide.host.packet

import dev.aide.agent.llm.LlmMessage
import dev.aide.agent.llm.LlmRequest
import dev.aide.agent.llm.LlmResponse
import dev.aide.agent.ports.PacketExplanation
import dev.aide.agent.ports.PacketExplanations
import dev.aide.agent.provider.ConfiguredModel
import dev.aide.agent.provider.ModelProvider
import dev.aide.domain.AgentRun
import dev.aide.domain.FileChange
import dev.aide.domain.Hunk
import dev.aide.domain.HunkExplanation
import dev.aide.domain.HunkId
import dev.aide.domain.HunkRisk
import dev.aide.domain.LineKind
import dev.aide.domain.Task
import dev.aide.domain.normalizeGroupLabel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory

/**
 * Реализация [PacketExplanations] через выбранную модель (T-1.25, T-1.26, T-1.27).
 *
 * Один запрос на пакет (порциями при превышении бюджета), разбор JSON-ответа,
 * пропуск неизвестных id и битых элементов, деградация в пустой результат без исключений.
 * Распознаёт риски hunk'а (HunkRisk), связанные файлы и предложенную семантическую группу пакета.
 */
class ModelHunkExplainer(
    private val models: ModelProvider,
    private val budgetChars: Int = BUDGET_CHARS,
    private val maxLinesPerHunk: Int = MAX_LINES_PER_HUNK,
) : PacketExplanations {

    private val logger = LoggerFactory.getLogger(ModelHunkExplainer::class.java)

    override suspend fun explain(task: Task, run: AgentRun, files: List<FileChange>): PacketExplanation {
        currentCoroutineContext().ensureActive()
        val model = models.current().getOrElse { failure ->
            logger.info("объяснения hunk'ов не построены: модель не настроена ({})", failure)
            return PacketExplanation(emptyMap())
        }
        return explainWithModel(model, task, run, files)
    }

    private suspend fun explainWithModel(
        model: ConfiguredModel,
        task: Task,
        run: AgentRun,
        files: List<FileChange>,
    ): PacketExplanation {
        val hunks = files.flatMap { it.hunks }
        if (hunks.isEmpty()) return PacketExplanation(emptyMap())

        val knownIds = hunks.map { it.id }.toSet()
        val context = taskContext(task, run)
        val result = mutableMapOf<HunkId, HunkExplanation>()
        var semanticGroup: String? = null

        batches(hunks, context).forEach { batch ->
            currentCoroutineContext().ensureActive()
            val request = request(model.alias, context, batch)
            val response = model.client.complete(request)
            currentCoroutineContext().ensureActive()
            val parsed = parse(response, knownIds)
            result += parsed.hunks
            if (semanticGroup == null) {
                semanticGroup = parsed.semanticGroup
            }
            when (response) {
                is LlmResponse.Error -> logger.info(
                    "вызов {} для объяснений hunk'ов завершился ошибкой: {}",
                    model.alias,
                    response.kind,
                )
                is LlmResponse.Text -> logger.info(
                    "вызов {} для объяснений hunk'ов завершился; стоимость known={}, elapsedMs={}",
                    model.alias,
                    response.cost.known,
                    response.elapsedMillis,
                )
            }
        }
        return PacketExplanation(result, semanticGroup)
    }

    private fun taskContext(task: Task, run: AgentRun): String = buildString {
        appendLine("Задача: ${task.title}")
        appendLine("Цель: ${task.prompt}")
        if (run.plan.isNotEmpty()) {
            appendLine("План прогона:")
            run.plan.forEach { step ->
                appendLine("${step.index + 1}. ${step.summary}")
            }
        }
    }

    private fun batches(hunks: List<Hunk>, context: String): List<List<Hunk>> {
        val batches = mutableListOf<MutableList<Hunk>>()
        var current = mutableListOf<Hunk>()
        var currentLength = context.length + USER_SUFFIX_LENGTH

        hunks.forEach { hunk ->
            val text = hunkText(hunk)
            if (current.isNotEmpty() && currentLength + text.length > budgetChars) {
                batches += current
                current = mutableListOf()
                currentLength = context.length + USER_SUFFIX_LENGTH
            }
            current += hunk
            currentLength += text.length
        }
        if (current.isNotEmpty()) batches += current
        return batches
    }

    private fun hunkText(hunk: Hunk): String = buildString {
        appendLine(
            "[hunk id: ${hunk.id.value}, file: ${hunk.filePath}, " +
                "kind: ${hunk.kind}, startLine: ${hunk.startLine}, lines:"
        )
        val shown = hunk.lines.take(maxLinesPerHunk)
        shown.forEach { line ->
            append("  ")
            when (line.kind) {
                LineKind.ADDED -> append("+ ${line.newNumber ?: ""} ")
                LineKind.REMOVED -> append("- ${line.oldNumber ?: ""} ")
                LineKind.CONTEXT -> append("    ")
            }
            appendLine(line.text)
        }
        val omitted = hunk.lines.size - shown.size
        if (omitted > 0) {
            appendLine("  [... ещё $omitted строк ...]")
        }
        appendLine("]")
    }

    private fun request(alias: String, context: String, batch: List<Hunk>): LlmRequest {
        val userContent = buildString {
            append(context)
            batch.forEach { append(hunkText(it)) }
            append(USER_SUFFIX)
        }
        logger.debug("запрос объяснений hunk'ов к {} на {} блоков", alias, batch.size)
        return LlmRequest(
            messages = listOf(
                LlmMessage.system(SYSTEM_PROMPT),
                LlmMessage.user(userContent),
            ),
        )
    }

    private fun parse(response: LlmResponse, knownIds: Set<HunkId>): PacketExplanation = when (response) {
        is LlmResponse.Error -> {
            logger.warn("модель не вернула объяснения hunk'ов: {}", response.kind)
            PacketExplanation(emptyMap())
        }
        is LlmResponse.Text -> parseText(response.text, knownIds)
    }

    private fun parseText(text: String, knownIds: Set<HunkId>): PacketExplanation {
        val root = JsonExtractor.extractRoot(text)
        val group = (root as? JsonObject)?.let { obj ->
            normalizeGroupLabel(JsonExtractor.stringField(obj, "group"))
        }
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> JsonExtractor.arrayField(root, "explanations")
            else -> null
        }
        return when {
            root == null -> {
                logger.warn("ответ модели не содержит JSON-объекта или массива объяснений")
                PacketExplanation(emptyMap())
            }
            array == null -> {
                logger.warn("ответ модели не содержит массива объяснений")
                PacketExplanation(emptyMap(), group)
            }
            else -> PacketExplanation(parseHunkArray(array, knownIds), group)
        }
    }

    private fun parseHunkArray(array: JsonArray, knownIds: Set<HunkId>): Map<HunkId, HunkExplanation> = buildMap {
        array.forEach { element ->
            if (element !is JsonObject) {
                logger.warn("пропущен не-объект в массиве объяснений")
                return@forEach
            }
            val parsed = JsonExtractor.parseObject(element, knownIds)
            if (parsed == null) {
                logger.warn("пропущен битый или неизвестный элемент объяснения")
            } else {
                put(parsed.first, parsed.second)
            }
        }
    }

    private companion object {
        private const val BUDGET_CHARS = 24_000
        private const val MAX_LINES_PER_HUNK = 40
        private const val USER_SUFFIX = "Ответ:\n"
        private val USER_SUFFIX_LENGTH = USER_SUFFIX.length
        private const val SYSTEM_PROMPT =
            "Ты объясняешь отдельные блоки изменений в коде. Для каждого блока (hunk) " +
                "напиши, что именно изменено и зачем, в контексте цели задачи. Также выбери " +
                "одну краткую семантическую группу для всего пакета изменений (например, " +
                "«Авторизация», «Сетевой слой», «Тесты», «Рефакторинг») или оставь group пустым, " +
                "если уверенности нет. Ответ строго в формате JSON-объекта " +
                "{\"group\": \"<метка или пусто>\", \"explanations\": [...]} и ничего кроме. " +
                "Каждый элемент explanations: {\"id\": \"<hunk-id>\", \"what\": \"...\", " +
                "\"why\": \"...\", \"risks\": [\"<risk>\"]}. Поле risks опционально; " +
                "допустимые значения: PUBLIC_API, DATABASE_SCHEMA, DEFAULT_BEHAVIOR, PERMISSIONS. " +
                "Описывай только конкретный блок, не файл целиком."
    }
}

private object JsonExtractor {
    private val JSON = Json { ignoreUnknownKeys = true }
    private val FENCE_REGEX = Regex("""```json\s*([\s\S]*?)\s*```""", RegexOption.IGNORE_CASE)

    fun extractRoot(text: String): JsonElement? {
        val fenced = FENCE_REGEX.find(text)?.groupValues?.get(1)
        val candidate = fenced ?: text
        val structure = when (candidate.trimStart().firstOrNull()) {
            '{' -> findTopLevelStructure(candidate, '{', '}')
            '[' -> findTopLevelStructure(candidate, '[', ']')
            else -> findTopLevelStructure(candidate, '[', ']')
                ?: findTopLevelStructure(candidate, '{', '}')
        } ?: return null
        return try {
            JSON.parseToJsonElement(structure)
        } catch (_: Exception) {
            null
        }
    }

    fun parseObject(
        obj: JsonObject,
        knownIds: Set<HunkId>,
    ): Pair<HunkId, HunkExplanation>? {
        val id = stringField(obj, "id")
            ?.let { HunkId(it) }
            ?.takeIf { it in knownIds }
        val what = stringField(obj, "what")?.trim()?.takeIf { it.isNotEmpty() }
        val why = stringField(obj, "why")?.trim()?.takeIf { it.isNotEmpty() }
        val risks = stringListField(obj, "risks")
            ?.mapNotNull { raw ->
                runCatching { HunkRisk.valueOf(raw.uppercase()) }.getOrNull()
            }
            ?: emptyList()
        return if (id != null && what != null && why != null) {
            id to HunkExplanation(what = what, why = why, risks = risks)
        } else {
            null
        }
    }

    private fun findTopLevelStructure(text: String, open: Char, close: Char): String? {
        var from = 0
        while (from < text.length) {
            val start = text.indexOf(open, from)
            if (start == -1) break
            val end = scanBracketsEnd(text, start, open, close)
            if (end != -1) return text.substring(start, end + 1)
            from = start + 1
        }
        return null
    }

    private fun scanBracketsEnd(text: String, start: Int, open: Char, close: Char): Int {
        var depth = 1
        var i = start + 1
        var end = -1
        while (i < text.length && depth > 0) {
            val step = when (text[i]) {
                '"' -> skipStringStep(text, i, depth)
                else -> advanceBracketDepth(text[i], depth, i, end, open, close)
            }
            i = step.nextIndex
            depth = step.depth
            end = step.end
        }
        return end
    }

    @Suppress("LongParameterList")
    private fun advanceBracketDepth(
        c: Char,
        depth: Int,
        index: Int,
        end: Int,
        open: Char,
        close: Char,
    ): ScanStep {
        var newDepth = depth
        var newEnd = end
        if (c == open) newDepth++
        if (c == close) {
            newDepth--
            if (newDepth == 0) newEnd = index
        }
        return ScanStep(index + 1, newDepth, newEnd)
    }

    private fun skipStringStep(text: String, start: Int, depth: Int): ScanStep {
        val next = skipString(text, start)
        return if (next == -1) ScanStep(-1, -1, -1) else ScanStep(next, depth, -1)
    }

    private fun skipString(text: String, start: Int): Int {
        var i = start + 1
        while (i < text.length) {
            when (text[i]) {
                '\\' -> i += 2
                '"' -> return i + 1
                else -> i++
            }
        }
        return -1
    }

    fun stringField(obj: JsonObject, key: String): String? {
        val value = obj.entries.find { it.key.equals(key, ignoreCase = true) }?.value
        return if (value is JsonNull) null else value?.jsonPrimitive?.content
    }

    private fun stringListField(obj: JsonObject, key: String): List<String>? {
        val value = obj.entries.find { it.key.equals(key, ignoreCase = true) }?.value
        return when (value) {
            is JsonArray -> value.mapNotNull { element ->
                if (element is JsonNull) null else runCatching { element.jsonPrimitive.content }.getOrNull()
            }
            else -> null
        }
    }

    fun arrayField(obj: JsonObject, key: String): JsonArray? {
        val value = obj.entries.find { it.key.equals(key, ignoreCase = true) }?.value
        return if (value is JsonNull) null else value as? JsonArray
    }

    private data class ScanStep(val nextIndex: Int, val depth: Int, val end: Int)
}
