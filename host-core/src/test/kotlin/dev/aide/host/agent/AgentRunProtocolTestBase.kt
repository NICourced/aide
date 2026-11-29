package dev.aide.host.agent

import dev.aide.agent.RunPlanner
import dev.aide.agent.llm.LlmClient
import dev.aide.agent.llm.LlmRequest
import dev.aide.agent.llm.LlmResponse
import dev.aide.agent.llm.LlmToolCall
import dev.aide.agent.provider.AgentModels
import dev.aide.agent.provider.ConfiguredModel
import dev.aide.client.state.ConnectionState
import dev.aide.client.state.HostClient
import dev.aide.client.state.KtorHostConnection
import dev.aide.domain.AgentRun
import dev.aide.domain.AutonomyMode
import dev.aide.domain.Cost
import dev.aide.domain.ModelCheckFailure
import dev.aide.domain.Permission
import dev.aide.domain.PlanStep
import dev.aide.domain.RunState
import dev.aide.domain.StepStatus
import dev.aide.domain.Task
import dev.aide.domain.ToolPermission
import dev.aide.host.EmbeddedHost
import dev.aide.host.git.GitCliFixture
import dev.aide.host.store.DatabaseFactory
import dev.aide.host.workspace.TempRepoFixture
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.assertNotNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Общее состояние и вспомогательные функции для сквозных тестов протокола агента.
 *
 * Сеть и реальный провайдер не нужны: модель подставляется скриптованной (О-11).
 * Репозиторий нужен настоящий: ветка задачи создаётся в нём.
 */
abstract class AgentRunProtocolTestBase {

    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    protected val connections = mutableListOf<KtorHostConnection>()

    /** Репозиторий с коммитом: прогон начинается в ветке задачи (T-1.18). */
    protected val repo = TempRepoFixture().also { GitCliFixture.createRepo(it.root) }

    @AfterTest
    fun tearDown() {
        runBlocking { connections.forEach { runCatching { it.stop() } } }
        connections.clear()
        scope.cancel()
        repo.close()
    }

    protected fun newClient(host: EmbeddedHost, prefix: String): Pair<KtorHostConnection, HostClient> {
        val connection = KtorHostConnection(
            endpoint = host.endpoint,
            scope = scope,
            httpClient = HttpClient { install(WebSockets) },
        )
        connections += connection
        return connection to HostClient(connection, scope, requestIdPrefix = prefix)
    }

    protected suspend fun awaitConnected(connection: KtorHostConnection) {
        val state = withTimeoutOrNull(10_000) {
            while (connection.state.value !is ConnectionState.Connected) delay(20)
            connection.state.value
        }
        assertNotNull(state, "клиент не подключился: ${connection.state.value}")
    }

    /**
     * Открывает репозиторий воркспейса.
     *
     * Нужен каждому прогону: ветка задачи создаётся в открытом воркспейсе (T-1.18),
     * а без открытого репозитория задача падает кодом `no_workspace` — переключать нечего.
     */
    protected suspend fun openRepository(client: HostClient) {
        assertNotNull(client.openWorkspace(repo.root.toString()), "репозиторий обязан открыться")
    }

    /** Ветка из состояния хоста, каким его видит клиент; null — состояния ещё нет. */
    protected fun branchInHeader(client: HostClient): String? = client.session.value.hostState?.branch

    /** Ждёт, пока клиент увидит эту ветку: состояние он перезапрашивает сам, по событию. */
    protected suspend fun awaitBranch(client: HostClient, branch: String): String? = withTimeoutOrNull(10_000) {
        while (branchInHeader(client) != branch) delay(20)
        branch
    }

    /** Хеш ссылки ветки по версии git: ref — то, что повторный запуск переписывать не должен. */
    protected fun refOf(branch: String): String =
        GitCliFixture.run(listOf("git", "rev-parse", "refs/heads/$branch"), repo.root).output.trim()

    /** Короткий хеш HEAD по версии git: ветка создаётся от него, а не сдвигает его. */
    protected fun headOfRepo(): String = GitCliFixture.headShortHash(repo.root)

    protected suspend fun awaitRun(client: HostClient, predicate: (AgentRun) -> Boolean): AgentRun? =
        withTimeoutOrNull(10_000) {
            while (!client.session.value.runs.any(predicate)) delay(20)
            client.session.value.runs.first(predicate)
        }

    protected suspend fun awaitTask(client: HostClient, predicate: (Task) -> Boolean): Task? =
        withTimeoutOrNull(10_000) {
            while (!client.session.value.tasks.any(predicate)) delay(20)
            client.session.value.tasks.first(predicate)
        }

    protected fun fixedPlanner(stepCount: Int): RunPlanner = RunPlanner { _, _, _ ->
        List(stepCount) { index -> PlanStep(index = index, summary = "шаг $index", status = StepStatus.PENDING) }
    }

    /**
     * Источник модели со скриптованным клиентом (T-1.56).
     *
     * Настоящий провайдер подставляется в этот тест моделью, а не реестром: проверяются
     * транспорт и состояния прогона, а не разбор ответа провайдера (О-11). Проверка
     * доступа объявлена явно: у источника без транспорта проверять нечего, и говорить
     * об этом обязан он сам, а не умолчание общего интерфейса.
     */
    protected fun scripted(client: LlmClient): AgentModels = object : AgentModels {

        override fun current(): Result<ConfiguredModel> = Result.success(ConfiguredModel("test/scripted", client))

        override suspend fun check(alias: String): ModelCheckFailure? = ModelCheckFailure.Unsupported
    }

    protected fun tempDatabase(): Path = Files.createTempFile("aide-agent", ".db")

    /**
     * Репозиторий с закоммиченным файлом и чистым деревом.
     *
     * Чистое дерево здесь существенно: незакоммиченные правки фикстуры уехали бы в отложенные
     * (T-1.59), и тогда проверялся бы их возврат, а не возврат дерева к снапшоту.
     */
    protected fun cleanRepoWithFile(): Path {
        val newRepo = GitCliFixture.createRepo(Files.createTempDirectory("aide-stop-repo"))
        GitCliFixture.run(listOf("git", "add", "-A"), newRepo)
        GitCliFixture.run(listOf("git", "commit", "-m", "чистое дерево"), newRepo)
        newRepo.resolve(FILE).writeText(CONTENT)
        GitCliFixture.run(listOf("git", "add", FILE), newRepo)
        GitCliFixture.run(listOf("git", "commit", "-m", "файл для правки"), newRepo)
        return newRepo
    }

    /** Разрешает запись в базе до старта хоста: без этого вызов упрётся в объявленное умолчание ASK. */
    protected fun allowWrite(database: Path) {
        val seed = DatabaseFactory.open(database)
        try {
            seed.permissions.save(ToolPermission(WRITE_FILE, Permission.ALLOW, Permission.ALLOW))
        } finally {
            seed.close()
        }
    }
}

/** Модель отвечает сразу: прогон доходит до завершения. */
class TextModel : LlmClient {
    override suspend fun complete(request: LlmRequest): LlmResponse =
        LlmResponse.Text(text = "готово", cost = Cost(), elapsedMillis = 1)
}

/**
 * Модель, которая держит первый вызов открытым, пока тест не разрешит (T-1.5).
 *
 * Пока она молчит, прогон идёт — и единственный способ увидеть его время и стоимость
 * в клиенте — событие прогресса. Второй ответ складывается с первым по стоимости,
 * чтобы итог можно было сверить с суммой ответов, а не с последним из них.
 */
class ProgressModel : LlmClient {

    private val release = CompletableDeferred<Unit>()
    private val calls = AtomicInteger(0)

    /** Разрешает первый ответ модели. */
    fun release() {
        release.complete(Unit)
    }

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val index = calls.incrementAndGet()
        return if (index == 1) {
            release.await()
            LlmResponse.Text(
                text = "",
                cost = Cost(amountMicros = 5, known = true),
                elapsedMillis = 3,
                toolCalls = listOf(
                    LlmToolCall(id = "progress-call", name = FIND_FILES, arguments = """{"mask":"*"}"""),
                ),
            )
        } else {
            LlmResponse.Text(text = "готово", cost = Cost(amountMicros = 7, known = true), elapsedMillis = 4)
        }
    }
}

/**
 * Модель, записывающая заданные файлы и затем замолкающая: так проверяется возврат дерева.
 *
 * Каждый вызов просит одну запись; когда записи кончились, модель не отвечает никогда.
 * Именно на этом вызове прогон и застаёт стоп: работа агента уже сделана, а шаг ещё
 * не завершён — ровно тот случай, ради которого нужна точка отката.
 */
class StopAfterWritesModel(private val writes: List<Pair<String, String>>) : LlmClient {

    private val calls = AtomicInteger(0)

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val index = calls.incrementAndGet()
        if (index > writes.size) return awaitCancellation()
        val (path, content) = writes[index - 1]
        return LlmResponse.Text(
            text = "",
            cost = Cost(),
            elapsedMillis = 1,
            toolCalls = listOf(
                LlmToolCall(
                    id = "stop-$index",
                    name = WRITE_FILE,
                    arguments = """{"path":"$path","content":"$content"}""",
                ),
            ),
        )
    }
}

/**
 * Модель, просящая вызов инструмента, а затем завершающая шаг.
 *
 * Счётчик вызовов открыт тесту: по нему проверяется, что до решения модель не спрашивали.
 */
class ToolFirstModel : LlmClient {

    /** Сколько раз модель спросили; до решения обязано оставаться нулём. */
    val calls = AtomicInteger(0)

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val index = calls.incrementAndGet()
        return if (index == 1) {
            val call = LlmToolCall(id = "plan-call", name = FIND_FILES, arguments = """{"mask":"*"}""")
            LlmResponse.Text(text = "", cost = Cost(), elapsedMillis = 1, toolCalls = listOf(call))
        } else {
            LlmResponse.Text(text = "готово", cost = Cost(), elapsedMillis = 1)
        }
    }
}

/** Модель не отвечает никогда: прогон остаётся RUNNING до перезапуска хоста. */
class BlockingModel : LlmClient {
    override suspend fun complete(request: LlmRequest): LlmResponse = awaitCancellation()
}

/**
 * Модель, ждущая явного разрешения: так тест управляет моментом паузы и стопа.
 *
 * `block()` ставит новый барьер, поэтому следующий прогон снова зависает на вызове —
 * именно так проверяется стоп, который обязан прервать незавершённый вызов.
 */
class GateModel : LlmClient {
    @Volatile
    private var gate = CompletableDeferred<Unit>()

    fun release() {
        gate.complete(Unit)
    }

    fun block() {
        gate = CompletableDeferred()
    }

    override suspend fun complete(request: LlmRequest): LlmResponse {
        gate.await()
        return LlmResponse.Text(text = "готово", cost = Cost(), elapsedMillis = 1)
    }
}

/** Имя инструмента, которым модель просит работу в проверке стоянки плана (T-1.2). */
const val FIND_FILES: String = "find_files"

/** Инструмент правки файла: им модель меняет файл и создаёт новый в проверке стопа (T-1.4). */
const val WRITE_FILE: String = "write_file"

/** Файл, который агент правит: снапшот прогона хранит его исходное содержимое (T-1.4). */
const val FILE: String = "hello.txt"

/** Содержимое файла в снапшоте: к нему дерево обязано вернуться после стопа. */
const val CONTENT: String = "исходное содержимое\n"

/** Содержимое, которым агент правит файл: отличается от исходного, иначе правки не видно. */
const val WRITTEN: String = "изменено агентом\n"

/** Новый файл, созданный прогоном: после стопа его быть не должно. */
const val GENERATED: String = "src/Generated.kt"

/** Содержимое нового файла прогона: по нему видно, что запись действительно состоялась. */
const val GENERATED_CONTENT: String = "class Generated"

/** Неотслеживаемый файл человека: на время прогона он откладывается и обязан вернуться. */
const val HUMAN_FILE: String = "правка человека\n"

/** Игнорируемый файл человека внутри неотслеживаемого каталога: его возврат дерева не трогает. */
const val IGNORED_ARTEFACT: String = "артефакт сборки\n"

/** Сколько ждать правки агента до стопа: работа идёт через ws, базу и git. */
const val STOP_WAIT_MILLIS: Long = 10_000

/** Пауза, за которую стоянка обязана не сдвинуться: прогон не должен начать работу сам. */
const val STANDSTILL_SETTLE_MILLIS: Long = 200
