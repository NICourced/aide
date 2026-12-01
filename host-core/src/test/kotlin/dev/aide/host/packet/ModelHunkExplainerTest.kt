package dev.aide.host.packet

import dev.aide.agent.llm.LlmClient
import dev.aide.agent.llm.LlmErrorKind
import dev.aide.agent.llm.LlmMessage
import dev.aide.agent.llm.LlmRequest
import dev.aide.agent.llm.LlmResponse
import dev.aide.agent.provider.ConfiguredModel
import dev.aide.agent.provider.ModelProvider
import dev.aide.domain.AgentRun
import dev.aide.domain.AutonomyMode
import dev.aide.domain.Cost
import dev.aide.domain.FileChange
import dev.aide.domain.FileChangeKind
import dev.aide.domain.Hunk
import dev.aide.domain.HunkExplanation
import dev.aide.domain.HunkId
import dev.aide.domain.HunkKind
import dev.aide.domain.HunkLine
import dev.aide.domain.HunkRisk
import dev.aide.domain.LineKind
import dev.aide.domain.PlanStep
import dev.aide.domain.RiskLevel
import dev.aide.domain.RunId
import dev.aide.domain.RunState
import dev.aide.domain.SnapshotRef
import dev.aide.domain.StepStatus
import dev.aide.domain.Task
import dev.aide.domain.TaskId
import dev.aide.domain.TaskStatus
import dev.aide.fixtures.StageFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.datetime.Instant

/**
 * Построение объяснений hunk'ов через модель (T-1.25).
 *
 * Проверяет промпт, разбор ответа, отказоустойчивость, обрезку длинных hunk'ов,
 * порционные запросы и отмену.
 */
class ModelHunkExplainerTest {

    private val task = Task(
        id = TaskId("t-1"),
        title = "Авторизация",
        prompt = "Сделай вход",
        branch = "ai/t-1",
        status = TaskStatus.RUNNING,
        createdAt = Instant.fromEpochMilliseconds(1_758_535_200_000),
    )

    private val run = AgentRun(
        id = RunId("r-1"),
        taskId = task.id,
        state = RunState.FINISHED,
        mode = AutonomyMode.ASK_BEFORE_CHANGES,
        plan = listOf(
            PlanStep(index = 0, summary = "Разобрать Login.kt", status = StepStatus.DONE),
            PlanStep(index = 1, summary = "Добавить scope", status = StepStatus.DONE),
        ),
        snapshots = listOf(SnapshotRef("refs/ai/snap/1")),
        startedAt = Instant.fromEpochMilliseconds(1_758_535_200_000),
        finishedAt = Instant.fromEpochMilliseconds(1_758_535_206_000),
        elapsedMillis = 6000,
    )

    @Test
    fun `запрос содержит id и содержимое каждого hunk'а и цель задачи`() = runBlocking {
        val h1 = hunk("h-1", "src/A.kt", listOf("old"))
        val h2 = hunk("h-2", "src/B.kt", listOf("new"))
        val files = listOf(fileWithHunks(h1, h2))
        val response = jsonResponse(mapOf("h-1" to ("what" to "why"), "h-2" to ("what" to "why")))
        val client = RecordingLlmClient(response)
        val explainer = explainer(client)

        explainer.explain(task, run, files)

        val request = client.requests.single()
        val user = request.messages.single { it.role.name == "USER" }.content
        assertTrue(user.contains("Задача: Авторизация"), "заголовок задачи в промпте")
        assertTrue(user.contains("Сделай вход"), "цель задачи в промпте")
        assertTrue(user.contains("Разобрать Login.kt"), "первый шаг плана в промпте")
        assertTrue(user.contains("Добавить scope"), "второй шаг плана в промпте")
        assertTrue(user.contains("h-1"), "id первого hunk'а в промпте")
        assertTrue(user.contains("h-2"), "id второго hunk'а в промпте")
        assertTrue(user.contains("old"), "содержимое первого hunk'а в промпте")
        assertTrue(user.contains("new"), "содержимое второго hunk'а в промпте")
    }

    @Test
    fun `ответ JSON раскладывается по правильным id`() = runBlocking {
        val h1 = hunk("h-1", "src/A.kt", listOf("a"))
        val h2 = hunk("h-2", "src/B.kt", listOf("b"))
        val files = listOf(fileWithHunks(h1, h2))
        val client = RecordingLlmClient(
            jsonResponse(
                mapOf(
                    "h-1" to ("Заменил a" to "Нужна буква a"),
                    "h-2" to ("Заменил b" to "Нужна буква b"),
                ),
            ),
        )

        val result = explainer(client).explain(task, run, files)

        assertEquals(2, result.size)
        assertEquals("Заменил a", result[h1.id]?.what)
        assertEquals("Нужна буква b", result[h2.id]?.why)
    }

    @Test
    fun `неизвестный id и битый элемент пропускаются, остальные сохраняются`() = runBlocking {
        val h1 = hunk("h-1", "src/A.kt", listOf("a"))
        val h2 = hunk("h-2", "src/B.kt", listOf("b"))
        val files = listOf(fileWithHunks(h1, h2))
        val response = LlmResponse.Text(
            text = """
                ```json
                [
                  {"id": "h-1", "what": "Первый", "why": "Один"},
                  {"id": "unknown", "what": "Лишний", "why": "Нет"},
                  {"id": "h-2", "what": "", "why": "Пустой what"},
                  {"id": "h-2", "what": "Второй", "why": "Два"}
                ]
                ```
            """.trimIndent(),
            cost = Cost(),
            elapsedMillis = 1,
        )

        val result = explainer(RecordingLlmClient(response)).explain(task, run, files)

        assertEquals(2, result.size)
        assertEquals("Первый", result[h1.id]?.what)
        assertEquals("Второй", result[h2.id]?.what)
    }

    @Test
    fun `fence JSON в верхнем регистре распознаётся`() = runBlocking {
        val h1 = hunk("h-1", "src/A.kt", listOf("a"))
        val files = listOf(fileWithHunks(h1))
        val response = LlmResponse.Text(
            text = """
                Ложный массив: [один]
                ```JSON
                [{"id": "h-1", "what": "Что", "why": "Потому"}]
                ```
            """.trimIndent(),
            cost = Cost(),
            elapsedMillis = 1,
        )

        val result = explainer(RecordingLlmClient(response)).explain(task, run, files)

        assertEquals("Что", result[h1.id]?.what)
        assertEquals("Потому", result[h1.id]?.why)
    }

    @Test
    fun `ключи id what why в верхнем регистре распознаются`() = runBlocking {
        val h1 = hunk("h-1", "src/A.kt", listOf("a"))
        val files = listOf(fileWithHunks(h1))
        val response = LlmResponse.Text(
            text = """[{ "ID": "h-1", "WHAT": "Что", "WHY": "Потому" }]""",
            cost = Cost(),
            elapsedMillis = 1,
        )

        val result = explainer(RecordingLlmClient(response)).explain(task, run, files)

        assertEquals("Что", result[h1.id]?.what)
        assertEquals("Потому", result[h1.id]?.why)
    }

    @Test
    fun `закрывающая скобка внутри строки не ломает разбор массива`() = runBlocking {
        val h1 = hunk("h-1", "src/A.kt", listOf("a"))
        val h2 = hunk("h-2", "src/B.kt", listOf("b"))
        val files = listOf(fileWithHunks(h1, h2))
        val response = LlmResponse.Text(
            text = "[\n" +
                "  {\"id\": \"h-1\", \"what\": \"array] closes\", \"why\": \"потому что ]\"},\n" +
                "  {\"id\": \"h-2\", \"what\": \"second\", \"why\": \"value\"}\n" +
                "]\n" +
                "]\n" +
                "Примечание: ]",
            cost = Cost(),
            elapsedMillis = 1,
        )

        val result = explainer(RecordingLlmClient(response)).explain(task, run, files)

        assertEquals(2, result.size)
        assertEquals("array] closes", result[h1.id]?.what)
        assertEquals("потому что ]", result[h1.id]?.why)
        assertEquals("second", result[h2.id]?.what)
    }

    @Test
    fun `не-JSON ответ даёт пустую map без исключения`() = runBlocking {
        val files = listOf(fileWithHunks(hunk("h-1", "src/A.kt", listOf("a"))))
        val client = RecordingLlmClient(LlmResponse.Text(text = "Просто текст", cost = Cost(), elapsedMillis = 1))

        val result = explainer(client).explain(task, run, files)

        assertTrue(result.isEmpty())
    }

    @Test
    fun `поле со значением null не декодируется как строка null`() = runBlocking {
        val h1 = hunk("h-1", "src/A.kt", listOf("a"))
        val files = listOf(fileWithHunks(h1))
        val response = LlmResponse.Text(
            text = """[{ "id": "h-1", "what": "Что", "why": null }]""",
            cost = Cost(),
            elapsedMillis = 1,
        )

        val result = explainer(RecordingLlmClient(response)).explain(task, run, files)

        assertTrue(result.isEmpty())
    }

    @Test
    fun `LlmResponse Error даёт пустую map`() = runBlocking {
        val files = listOf(fileWithHunks(hunk("h-1", "src/A.kt", listOf("a"))))
        val client = RecordingLlmClient(LlmResponse.Error(LlmErrorKind.REQUEST_FAILED))

        val result = explainer(client).explain(task, run, files)

        assertTrue(result.isEmpty())
    }

    @Test
    fun `Result failure от провайдера даёт пустую map без вызова клиента`() = runBlocking {
        val files = listOf(fileWithHunks(hunk("h-1", "src/A.kt", listOf("a"))))
        val client = RecordingLlmClient(jsonResponse(mapOf("h-1" to ("x" to "y"))))
        val provider = ModelProvider { Result.failure(IllegalStateException("не настроена")) }

        val result = ModelHunkExplainer(models = provider).explain(task, run, files)

        assertTrue(result.isEmpty())
        assertEquals(0, client.requests.size, "клиент не вызывался")
    }

    @Test
    fun `обрезка длинного hunk'а помечена в промпте`() = runBlocking {
        val lines = (1..45).map { "строка $it" }
        val files = listOf(fileWithHunks(hunk("h-long", "src/Long.kt", lines)))
        val client = RecordingLlmClient(jsonResponse(mapOf("h-long" to ("what" to "why"))))

        explainer(client, maxLinesPerHunk = 40).explain(task, run, files)

        val user = client.requests.single().messages.single { it.role.name == "USER" }.content
        assertTrue(user.contains("строка 1"), "первая строка присутствует")
        assertTrue(user.contains("строка 40"), "сороковая строка присутствует")
        assertTrue(user.contains("[... ещё 5 строк ...]"), "обрезка помечена")
        assertTrue(!user.contains("строка 41"), "сорок первая строка не попала в промпт")
    }

    @Test
    fun `превышение бюджета делит запрос на порции`() = runBlocking {
        val hunks = (1..3).map { index ->
            hunk("h-$index", "src/F.kt", listOf("x".repeat(400)))
        }
        val files = listOf(fileWithHunks(*hunks.toTypedArray()))
        var calls = 0
        val client = RequestAwareLlmClient { request ->
            calls++
            jsonResponse(extractIds(request).associateWith { ("what-$it" to "why-$it") })
        }

        val result = explainer(client, budgetChars = 500).explain(task, run, files)

        assertTrue(calls > 1, "запросов больше одного")
        assertEquals(3, result.size)
        hunks.forEach { hunk ->
            assertEquals("what-${hunk.id.value}", result[hunk.id]?.what)
        }
    }

    @Test
    fun `отмена корутины пробрасывается из suspension`() = runBlocking {
        val files = listOf(fileWithHunks(hunk("h-1", "src/A.kt", listOf("a"))))
        val suspended = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val client = object : LlmClient {
            override suspend fun complete(request: LlmRequest): LlmResponse {
                suspended.complete(Unit)
                // Настоящая suspension-точка. Отмена родителя не прерывает await(),
                // потому что клиент выполняется в NonCancellable; поэтому ensureActive()
                // после complete() — единственное место, где отмена пробрасывается наружу.
                withContext(NonCancellable) { finish.await() }
                return LlmResponse.Text(text = "[]", cost = Cost(), elapsedMillis = 1)
            }
        }
        val explainer = explainer(client)
        var exception: Throwable? = null
        val job: Job = launch(Dispatchers.Default) {
            try {
                explainer.explain(task, run, files)
                fail("должно было отмениться")
            } catch (error: CancellationException) {
                exception = error
            }
        }
        suspended.await() // корутина вошла в complete() и висит на await()
        job.cancel()
        finish.complete(Unit) // возобновляем клиента после отмены job
        job.join()
        assertNotNull(exception, "отмена проброшена")
        Unit
    }

    @Test
    fun `пакет из 20 hunk'ов в одном файле получает различимые объяснения`() = runBlocking {
        val packet = StageFixtures.packetSingleFile()
        val client = RequestAwareLlmClient { request ->
            val ids = extractIds(request)
            jsonResponse(ids.associateWith { id -> ("что-$id" to "зачем-$id") })
        }

        val result = explainer(client).explain(task, run, packet.files)

        val explanations = packet.files.flatMap { it.hunks }.mapNotNull { result[it.id] }
        assertEquals(20, explanations.size, "все 20 hunk'ов объяснены")
        val whats = explanations.map { it.what }.toSet()
        val whys = explanations.map { it.why }.toSet()
        assertEquals(20, whats.size, "what различаются между блоками")
        assertEquals(20, whys.size, "why различаются между блоками")
    }

    @Test
    fun `поле risks распознаётся в разном регистре`() {
        runBlocking {
            val h1 = hunk("h-1", "src/A.kt", listOf("a"))
            val files = listOf(fileWithHunks(h1))
            val response = LlmResponse.Text(
                text = """
                    [{ "id": "h-1", "what": "Что", "why": "Потому", "risks": ["default_behavior", "PUBLIC_API"] }]
                """.trimIndent(),
                cost = Cost(),
                elapsedMillis = 1,
            )

            val result = explainer(RecordingLlmClient(response)).explain(task, run, files)

            val risks = result[h1.id]?.risks
            assertEquals(listOf(HunkRisk.DEFAULT_BEHAVIOR, HunkRisk.PUBLIC_API), risks)
        }
    }

    @Test
    fun `неизвестные риски отбрасываются`() {
        runBlocking {
            val h1 = hunk("h-1", "src/A.kt", listOf("a"))
            val files = listOf(fileWithHunks(h1))
            val response = LlmResponse.Text(
                text = """
                    [{ "id": "h-1", "what": "Что", "why": "Потому", "risks": ["DEFAULT_BEHAVIOR", "BOGUS", " permissions "] }]
                """.trimIndent(),
                cost = Cost(),
                elapsedMillis = 1,
            )

            val result = explainer(RecordingLlmClient(response)).explain(task, run, files)

            assertEquals(listOf(HunkRisk.DEFAULT_BEHAVIOR), result[h1.id]?.risks)
        }
    }

    private fun explainer(
        client: LlmClient,
        budgetChars: Int = 24_000,
        maxLinesPerHunk: Int = 40,
    ): ModelHunkExplainer {
        val provider = ModelProvider { Result.success(ConfiguredModel(alias = "test/model", client = client)) }
        return ModelHunkExplainer(
            models = provider,
            budgetChars = budgetChars,
            maxLinesPerHunk = maxLinesPerHunk,
        )
    }

    private fun hunk(id: String, path: String, lines: List<String>): Hunk = Hunk(
        id = HunkId(id),
        filePath = path,
        startLine = 1,
        kind = HunkKind.REPLACE,
        risk = RiskLevel.NORMAL,
        lines = lines.mapIndexed { index, text ->
            HunkLine(
                kind = if (index % 2 == 0) LineKind.CONTEXT else LineKind.ADDED,
                oldNumber = if (index % 2 == 0) index + 1 else null,
                newNumber = index + 1,
                text = text,
            )
        },
    )

    private fun fileWithHunks(vararg hunks: Hunk): FileChange = FileChange(
        path = hunks.first().filePath,
        changeKind = FileChangeKind.MODIFIED,
        hunks = hunks.toList(),
        addedLines = hunks.size,
        removedLines = 0,
    )

    private fun jsonResponse(values: Map<String, Pair<String, String>>): LlmResponse.Text {
        val array = values.entries.joinToString(
            prefix = "[",
            postfix = "]",
            separator = ",",
        ) { (id, pair) ->
            """{"id": "$id", "what": "${pair.first}", "why": "${pair.second}"}"""
        }
        return LlmResponse.Text(text = array, cost = Cost(), elapsedMillis = 1)
    }

    private fun extractIds(request: LlmRequest): List<String> {
        val user = request.messages.single { it.role.name == "USER" }.content
        return Regex("""\[hunk id: ([^,]+),""")
            .findAll(user)
            .map { it.groupValues[1] }
            .toList()
    }

    private class RecordingLlmClient(private val response: LlmResponse) : LlmClient {
        val requests = mutableListOf<LlmRequest>()
        override suspend fun complete(request: LlmRequest): LlmResponse {
            requests += request
            return response
        }
    }

    private class RequestAwareLlmClient(private val respond: (LlmRequest) -> LlmResponse) : LlmClient {
        override suspend fun complete(request: LlmRequest): LlmResponse = respond(request)
    }
}
