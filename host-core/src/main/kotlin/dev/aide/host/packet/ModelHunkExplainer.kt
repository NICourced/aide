package dev.aide.host.packet

import dev.aide.agent.llm.LlmMessage
import dev.aide.agent.llm.LlmRequest
import dev.aide.agent.llm.LlmResponse
import dev.aide.agent.ports.HunkExplanations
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory

/**
 * Реализация [HunkExplanations] через выбранную модель (T-1.25, T-1.26).
 *
 * Один запрос на пакет (порциями при превышении бюджета), разбор JSON-ответа,
 * пропуск неизвестных id и битых элементов, деградация в пустую map без исключений.
 * Распознаёт риски hunk'а (HunkRisk) и возвращает их в объяснении.
 */
class ModelHunkExplainer(
    private val models: ModelProvider,
    private val budgetChars: Int = BUDGET_CHARS,
    private val maxLinesPerHunk: Int = MAX_LINES_PER_HUNK,
) : HunkExplanations {

    private val logger = LoggerFactory.getLogger(ModelHunkExplainer::class.java)

    override suspend fun explain(task: Task, run: AgentRun, files: List<FileChange>): Map<HunkId, HunkExplanation> {
        currentCoroutineContext().ensureActive()
        val model = models.current().getOrElse { failure ->
            logger.info("объяснения hunk'ов не построены: модель не настроена ({})", failure)
            return emptyMap()
        }
        return explainWithModel(model, task, run, files)
    }

    private suspend fun explainWithModel(
        model: ConfiguredModel,
        task: Task,
        run: AgentRun,
        files: List<FileChange>,
    ): Map<HunkId, HunkExplanation> {
        val hunks = files.flatMap { it.hunks }
        if (hunks.isEmpty()) return emptyMap()

        val knownIds = hunks.map { it.id }.toSet()
        val context = taskContext(task, run)
        val result = mutableMapOf<HunkId, HunkExplanation>()

        batches(hunks, context).forEach { batch ->
            currentCoroutineContext().ensureActive()
            val request = request(model.alias, context, batch)
            val response = model.client.complete(request)
            currentCoroutineContext().ensureActive()
            result += parse(response, knownIds)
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
        return result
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

    private fun parse(response: LlmResponse, knownIds: Set<HunkId>): Map<HunkId, HunkExplanation> = when (response) {
        is LlmResponse.Error -> {
            logger.warn("модель не вернула объяснения hunk'ов: {}", response.kind)
            emptyMap()
        }
        is LlmResponse.Text -> parseText(response.text, knownIds)
    }

    private fun parseText(text: String, knownIds: Set<HunkId>): Map<HunkId, HunkExplanation> {
        val array = JsonExtractor.extractArray(text) ?: run {
            logger.warn("ответ модели не содержит JSON-массива объяснений")
            return emptyMap()
        }
        return buildMap {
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
    }

    private companion object {
        private const val BUDGET_CHARS = 24_000
        private const val MAX_LINES_PER_HUNK = 40
        private const val USER_SUFFIX = "Ответ:\n"
        private val USER_SUFFIX_LENGTH = USER_SUFFIX.length
        private const val SYSTEM_PROMPT =
            "Ты объясняешь отдельные блоки изменений в коде. Для каждого блока (hunk) " +
                "напиши, что именно изменено и зачем, в контексте цели задачи. Ответ строго " +
                "в формате JSON-массива объектов {\"id\": \"<hunk-id>\", \"what\": \"...\", " +
                "\"why\": \"...\", \"risks\": [\"<risk>\"]} и ничего кроме. Поле risks " +
                "опционально; допустимые значения: PUBLIC_API, DATABASE_SCHEMA, DEFAULT_BEHAVIOR, " +
                "PERMISSIONS. Описывай только конкретный блок, не файл целиком."
    }
}

private object JsonExtractor {
    private val JSON = Json { ignoreUnknownKeys = true }
    private val FENCE_REGEX = Regex("""```json\s*([\s\S]*?)\s*```""", RegexOption.IGNORE_CASE)

    fun extractArray(text: String): JsonArray? {
        val fenced = FENCE_REGEX.find(text)?.groupValues?.get(1)
        val candidate = fenced ?: text
        val arrayText = findTopLevelArray(candidate) ?: return null
        return try {
            JSON.parseToJsonElement(arrayText) as? JsonArray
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
        val risks = parseRisks(obj)
        return if (id != null && what != null && why != null) {
            id to HunkExplanation(what = what, why = why, risks = risks)
        } else {
            null
        }
    }

    private fun parseRisks(obj: JsonObject): List<HunkRisk> =
        stringListField(obj, "risks")
            ?.mapNotNull { raw ->
                runCatching { HunkRisk.valueOf(raw.uppercase()) }.getOrNull()
            }
            ?: emptyList()

    private fun findTopLevelArray(text: String): String? {
        var from = 0
        while (from < text.length) {
            val start = text.indexOf('[', from)
            if (start == -1) break
            val end = scanArrayEnd(text, start)
            if (end != -1) return text.substring(start, end + 1)
            from = start + 1
        }
        return null
    }

    private fun scanArrayEnd(text: String, start: Int): Int {
        var depth = 1
        var i = start + 1
        var end = -1
        while (i < text.length && depth > 0) {
            val step = when (text[i]) {
                '"' -> skipStringStep(text, i, depth)
                else -> advanceArrayDepth(text[i], depth, i, end)
            }
            i = step.nextIndex
            depth = step.depth
            end = step.end
        }
        return end
    }

    private fun advanceArrayDepth(c: Char, depth: Int, index: Int, end: Int): ScanStep {
        var newDepth = depth
        var newEnd = end
        if (c == '[') newDepth++
        if (c == ']') {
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

    private fun stringField(obj: JsonObject, key: String): String? {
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

    private data class ScanStep(val nextIndex: Int, val depth: Int, val end: Int)
}
