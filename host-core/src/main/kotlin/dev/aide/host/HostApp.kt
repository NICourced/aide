package dev.aide.host

import dev.aide.agent.AgentRunEngine
import dev.aide.agent.InterruptedRuns
import dev.aide.agent.LlmRunPlanner
import dev.aide.agent.RunPlanner
import dev.aide.agent.provider.AgentModels
import dev.aide.agent.provider.ProviderCatalog
import dev.aide.agent.provider.ProviderClients
import dev.aide.agent.provider.ProviderRegistry
import dev.aide.agent.ports.RepositoryPorts
import dev.aide.agent.ports.RunPorts
import dev.aide.agent.ports.Snapshots
import dev.aide.agent.ports.TaskBranches
import dev.aide.agent.ports.WorkStash
import dev.aide.agent.ports.ChangePackets
import dev.aide.agent.ports.PacketExplanations
import dev.aide.agent.ports.WorkspaceRestore
import dev.aide.agent.provider.SecretStore
import dev.aide.agent.tools.StepTools
import dev.aide.host.agent.AgentConfigHandler
import dev.aide.host.agent.AgentRunHandler
import dev.aide.host.agent.ChangeSnapshotGuard
import dev.aide.host.diff.LineDiffEngine
import dev.aide.host.packet.ChangePacketAssembler
import dev.aide.host.packet.ModelHunkExplainer
import dev.aide.host.packet.PacketContextReader
import dev.aide.host.agent.ClientMessageRouter
import dev.aide.host.agent.ModelSecretHandler
import dev.aide.host.agent.PendingApprovals
import dev.aide.host.agent.RunWorker
import dev.aide.host.agent.ServerRunEventSink
import dev.aide.host.agent.SnapshotRollbackHandler
import dev.aide.host.agent.StashRecovery
import dev.aide.host.agent.StepCommitGuard
import dev.aide.host.packet.AcceptPacketOperation
import dev.aide.host.agent.StoreRunRepository
import dev.aide.host.agent.StoreTaskRepository
import dev.aide.host.agent.StoreToolCallRecorder
import dev.aide.host.agent.TaskBranchGuard
import dev.aide.host.agent.TaskSnapshotGuard
import dev.aide.host.agent.WorkStashGuard
import dev.aide.host.agent.WorkspaceRestoreGuard
import dev.aide.host.config.AgentConfigStore
import dev.aide.host.server.ApprovalHandler
import dev.aide.host.server.ClientMessageHandler
import dev.aide.host.server.ClientSessions
import dev.aide.host.server.ProtocolServer
import dev.aide.host.server.StageZeroHandler
import dev.aide.host.server.ToolCallBroadcaster
import dev.aide.host.server.ToolLogHandler
import dev.aide.host.server.freeLoopbackPort
import dev.aide.host.risk.DeterministicChangeRisk
import dev.aide.host.store.DatabaseFactory
import dev.aide.host.store.HostStore
import dev.aide.host.workspace.OpenWorkspaces
import dev.aide.host.workspace.WorkspaceToolContext
import dev.aide.tools.AgentTool
import dev.aide.tools.ToolContext
import dev.aide.tools.ToolInvoker
import dev.aide.tools.ToolRegistry
import dev.aide.tools.CommitStepTool
import dev.aide.tools.file.FindFilesTool
import dev.aide.tools.file.ReadFileTool
import dev.aide.tools.file.SearchTextTool
import dev.aide.tools.file.WriteFileTool
import dev.aide.tools.limits.NetworkPolicy
import dev.aide.tools.permission.PermissionResolver
import dev.aide.tools.ports.ChangeSnapshots
import dev.aide.tools.ports.StepCommits
import dev.aide.host.server.ToolCallEvents
import dev.aide.tools.sandbox.RunCommandTool
import dev.aide.tools.sandbox.RunLintTool
import dev.aide.tools.sandbox.RunTestsTool
import dev.aide.protocol.HostMode
import dev.aide.protocol.ProtocolVersion
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.datetime.Clock
import org.koin.core.KoinApplication
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.module

/**
 * Composition root хоста: единственное место, где известно, из чего состоит хост.
 *
 * Модуль параметризован режимом и портом: эти значения отличают локальный хост от
 * удалённого, разделяемым состоянием они не являются. Путь к базе и к файлу настройки
 * моделей, планировщик и источник моделей — тоже параметры: тесты подставляют временные
 * файлы и скриптованную модель, а на чистой установке работает реестр по файлу, который
 * ещё пуст, — то есть «провайдер не настроен».
 *
 * Граф изолированный ([KoinApplication.init], а не глобальный контекст): хост поднимается
 * и в приложении, и в тестах — `EmbeddedHostTest` открывает его несколько раз за прогон,
 * а глобальный контекст Koin допускает только один запуск на процесс.
 */
object HostApp {

    /** Квалификатор режима: значение нужно и обработчику, и серверу. */
    val modeQualifier: Qualifier = named("hostMode")

    /** Квалификатор порта: сервер слушает именно его. */
    val portQualifier: Qualifier = named("hostPort")

    /** Квалификатор версии протокола, которую хост объявляет клиенту. */
    val versionQualifier: Qualifier = named("hostVersion")

    /**
     * Собирает части хоста: хранилище, обработчики, движок прогона и сервер.
     *
     * `ClientMessageRouter` регистрируется как [ClientMessageHandler]: сервер зависит
     * от интерфейса, а Koin сопоставляет определение по объявленному типу. Реестр
     * сессий ([ClientSessions]) — общий для сервера и рассылки событий прогона;
     * это и разрывает цикл «сервер → обработчик → движок → сервер».
     *
     * Режим хоста объявляется константой [HostMode.LOCAL]: параметром его никто не
     * подменял (режим — диагностическая надпись для клиента, поведение от него не
     * зависит), а привязка к адресу для реального удалённого хоста появляется в T-1.51.
     *
     * @param storage состояние хоста на диске: база и настройки моделей. Идёт сюда готовым,
     *   потому что экземпляр хранилища настроек должен быть один на хост: он же держит
     *   замок записи, и второй экземпляр на том же пути означал бы его отсутствие.
     */
    fun module(
        port: Int,
        storage: HostStorage,
        models: AgentModels,
        planner: RunPlanner,
    ): Module = module {
        single(modeQualifier) { HostMode.LOCAL }
        single(portQualifier) { port }
        // Версия протокола у хоста одна — текущая сборка: параметром её никто не
        // подменяет, а несовместимость версий проверяется на уровне сессии (§ 8.4).
        single(versionQualifier) { ProtocolVersion.CURRENT }
        single { storage.databasePath?.let(DatabaseFactory::open) ?: DatabaseFactory.open() }
        single { ClientSessions() }
        // Рассылка журнала (T-1.3): очередь живёт в графе, а отдельная корутина запускается
        // в open(); точка вызова публикует событие, не дожидаясь отправки.
        // bind: точка вызова получает порт `ToolCallEvents`, а open() — реализацию, чтобы
        // запустить рассылку. Koin разрешает по точному типу: без bind одной из двух
        // зависимостей не нашлось бы (T-1.18).
        single { ToolCallBroadcaster(sessions = get()) } bind ToolCallEvents::class
        single { PendingApprovals(sessions = get()) }
        // Открытые воркспейсы — одна точка правды и для обработчика клиента, и для
        // инструментов агента: воркспейс открывает клиент, а читает его агент (T-1.7).
        single { OpenWorkspaces() }
        reviewHandlers()
        // Ветка задачи: реализация порта объявлена по типу интерфейса, иначе Koin
        // разрешал бы её по точному имени класса и не нашёл бы движку (T-1.18).
        single<TaskBranches> { TaskBranchGuard(workspaces = get(), sessions = get()) }
        // Снапшоты: реализация порта объявлена по типу интерфейса по той же причине —
        // Koin разрешает по точному ключу типа (T-1.19). Защита «в использовании» берётся
        // из хранилища: какие снапшоты нужны незакрытым задачам, знает только хост.
        single<Snapshots> { TaskSnapshotGuard(workspaces = get(), store = get()) }
        // Точка отката перед изменяющим вызовом (T-1.8): тот же воркспейс и та же защита
        // «в использовании», но спрашивает её точка вызова, а не движок.
        single<ChangeSnapshots> { ChangeSnapshotGuard(workspaces = get(), store = get()) }
        // Отложенные правки: реализация — поверх открытого воркспейса (T-1.59).
        single<WorkStash> { WorkStashGuard(workspaces = get(), sessions = get()) }
        // Возврат дерева к снапшоту при остановке (T-1.4): тот же открытый воркспейс,
        // что и у снапшотов; порт разрешается по типу интерфейса по той же причине.
        single<WorkspaceRestore> { WorkspaceRestoreGuard(workspaces = get()) }
        // Фиксация шага (T-1.11): внутренний инструмент, порт разрешается по типу интерфейса.
        single<StepCommits> { StepCommitGuard(workspaces = get()) }
        single { StashRecovery(stashes = get(), store = get(), events = ServerRunEventSink(get())) }
        single { stepToolsOf(get(), get(), get(), WorkspaceToolContext(get()), StepToolPorts(get(), get())) }
        single<PacketExplanations> { ModelHunkExplainer(models = models) }
        single<ChangePackets> {
            ChangePacketAssembler(
                workspaces = get(),
                store = get<HostStore>(),
                sessions = get(),
                clock = Clock.System::now,
                explainer = get<PacketExplanations>(),
                diffEngine = LineDiffEngine(),
            )
        }
        single {
            AgentRunEngine(
                ports = RunPorts(
                    runs = StoreRunRepository(get<HostStore>().runs),
                    tasks = StoreTaskRepository(get<HostStore>().tasks),
                    events = ServerRunEventSink(get()),
                    packets = get<ChangePackets>(),
                ),
                models = models,
                planner = planner,
                tools = get(),
                repositories = RepositoryPorts(
                    branches = get(),
                    snapshots = get(),
                    workStash = get(),
                    restore = get(),
                ),
            )
        }
        single {
            AgentRunHandler(
                engine = get(),
                runs = get<HostStore>().runs,
                tasks = get<HostStore>().tasks,
                packets = get<HostStore>().packets,
                packetGroupOverrides = get<HostStore>().packetGroupOverrides,
            )
        }
        handlersModule(storage, models)
        single {
            ProtocolServer(
                handler = get(),
                hostVersion = get(versionQualifier),
                mode = get(modeQualifier),
                port = get(portQualifier),
                sessions = get(),
            )
        }
    }

    private fun Module.handlersModule(storage: HostStorage, models: AgentModels) {
        single {
            AgentConfigHandler(
                store = storage.config,
                checkModel = models::check,
                catalog = { ProviderCatalog.entries },
            )
        }
        single {
            ModelSecretHandler(
                store = storage.secrets,
                config = storage.config::load,
            )
        }
        // Журнал вызовов: чтение страницами и полное содержимое (T-1.3).
        single { ToolLogHandler(store = get<HostStore>().toolCalls) }
        // Откат к снапшоту: список, предпросмотр и обратный коммит (T-1.6).
        single {
            SnapshotRollbackHandler(
                workspaces = get(),
                runs = get<HostStore>().runs,
                sessions = get(),
            )
        }
        single<ClientMessageHandler> {
            ClientMessageRouter(
                stageZero = get<StageZeroHandler>(),
                agent = get<AgentRunHandler>(),
                approvals = ApprovalHandler(get()),
                modelSettings = ClientMessageRouter.ModelSettingsHandler(
                get<AgentConfigHandler>(),
                get<ModelSecretHandler>(),
            ),
                toolLog = get<ToolLogHandler>(),
                snapshots = get<SnapshotRollbackHandler>(),
            )
        }
    }

    /**
     * Поднимает хост на свободном порту loopback, если порт не задан явно.
     *
     * Перед запуском сервера незавершённые прогоны помечаются прерванными, а воркер
     * очереди начинает ждать задач: порядок важен — до первого клиента состояние
     * восстановлено, и очередь пуста (решение 8).
     *
     * Возвращает [EmbeddedHost] вместе с графом: `close()` освобождает порт, отменяет
     * корутины, закрывает хранилище, HTTP-клиент провайдеров и сам граф.
     *
     * @param databasePath путь к базе хоста; null — база приложения по умолчанию.
     *   Файл настроек моделей лежит рядом с базой: это часть состояния того же хоста,
     *   и уносить её в отдельный каталог значило бы однажды разойтись с базой.
     * @param models модели хоста; null — реестр по файлу настроек, то есть настоящее
     *   поведение приложения. Параметр существует для тестов, подставляющих
     *   скриптованную модель (О-11).
     * @param planner планировщик; по умолчанию спрашивает выбранную модель.
     * @param secrets защищённое хранилище ключей; null — выбор по платформе хоста.
     *   Параметр существует для тестов: настоящее хранилище (libsecret, DPAPI) есть не
     *   на всякой машине и не в CI, а путь «ключ из приложения» проверяться обязан всюду.
     */
    fun open(
        port: Int = freeLoopbackPort(),
        databasePath: Path? = null,
        models: AgentModels? = null,
        planner: RunPlanner = LlmRunPlanner(),
        secrets: SecretStore? = null,
    ): EmbeddedHost {
        val storage = HostStorage.of(databasePath, secrets)
        // Реестр и HTTP-клиент собираются только тогда, когда модели не подставлены:
        // подставленному источнику транспорта не нужно, а поднятый «на всякий случай»
        // реестр читал бы файл, которого в его ветке исполнения никто не спрашивает.
        val httpClient: HttpClient?
        val provider: AgentModels
        if (models == null) {
            httpClient = providerHttpClient()
            provider = ProviderRegistry(
                config = storage.config::load,
                clients = ProviderClients(httpClient),
                secrets = storage.secrets,
            )
        } else {
            httpClient = null
            provider = models
        }
        val graph = KoinApplication.init()
            .modules(module(port = port, storage = storage, models = provider, planner = planner))
        val store = graph.koin.get<HostStore>()
        InterruptedRuns(StoreRunRepository(store.runs), StoreTaskRepository(store.tasks)).markInterrupted()

        val engine = graph.koin.get<AgentRunEngine>()
        val workerJob = SupervisorJob()
        val hostScope = CoroutineScope(workerJob + Dispatchers.Default)
        RunWorker(engine).start(hostScope)
        // Рассылка журнала (T-1.3) — на том же job'е, что и воркер: close() отменяет его,
        // и корутина рассылки останавливается вместе с хостом.
        graph.koin.get<ToolCallBroadcaster>().start(hostScope)

        val server = graph.koin.get<ProtocolServer>()
        server.start()
        return EmbeddedHost(
            server = server,
            workerJob = workerJob,
            store = store,
            handler = graph.koin.get(),
            graph = graph,
            httpClient = httpClient,
        )
    }

    /** Обработчики ревью: принятие пакета и базовый обработчик клиента (T-1.20). */
    private fun Module.reviewHandlers() {
        single {
            AcceptPacketOperation(
                get<HostStore>().packets,
                get<HostStore>().decisions,
                get<HostStore>().tasks,
                get<HostStore>().runs,
                Clock.System::now,
            )
        }
        single { StageZeroHandler(
            mode = get(modeQualifier),
            workspaces = get(),
            packetContext = PacketContextReader(workspaces = get(), store = get<HostStore>()),
            acceptPacket = get(),
            onWorkspaceOpened = { get<StashRecovery>().afterRestart() },
        ) }
    }
}

/**
 * Инструменты шага, как их собирает хост: чтение, запись, терминал, тесты, линтер
 * и внутренняя фиксация (T-1.9, T-1.10, T-1.11).
 *
 * Список вынесен из Koin-определения: `commit_step` требует порт фиксации, `run_command` —
 * предел сети, и в модуле они собирались бы вместе с остальным графом, удлиняя `module`
 * сверх порога `LongMethod`.
 */
private fun hostTools(commits: StepCommits, network: NetworkPolicy): List<AgentTool> = listOf(
    ReadFileTool,
    FindFilesTool,
    SearchTextTool,
    WriteFileTool,
    RunCommandTool(network),
    RunTestsTool(),
    RunLintTool(),
    CommitStepTool(commits),
)

/**
 * Инструменты шага и их единственная точка вызова — одной сборкой (T-1.7, T-1.11).
 *
 * Реестр и точка вызова берутся из одного экземпляра: определения у модели и выполнение
 * обязаны быть про один набор, иначе модель позвала бы инструмент, которого точка вызова
 * не знает. Настройки прав — из хранилища хоста (§ 9), точка отката — хостовое знание
 * (T-1.8): модуль инструментов ни того, ни другого не знает.
 */
/** Порты точки вызова, которые нужны инструментам шага. */
private data class StepToolPorts(
    val events: ToolCallEvents,
    val approvals: PendingApprovals,
)

private fun stepToolsOf(
    store: HostStore,
    commits: StepCommits,
    snapshots: ChangeSnapshots,
    context: ToolContext,
    ports: StepToolPorts,
): StepTools {
    // Предел сети создаётся здесь, а не приходит из настроек: в этапе 1 список разрешённых
    // хостов задавать негде (интерфейс — этап 3), поэтому по умолчанию пуст и это отказ.
    val registry = ToolRegistry(hostTools(commits, NetworkPolicy()))
    return StepTools.of(
        registry = registry,
        invoker = ToolInvoker(
            registry = registry,
            permissions = PermissionResolver(store.permissions::load, ports.approvals::sessionPermission),
            recorder = StoreToolCallRecorder(store.toolCalls, ports.events),
            snapshots = snapshots,
            autonomy = dev.aide.tools.ports.AutonomyPorts(
                approval = ports.approvals,
                risk = DeterministicChangeRisk(store.runs),
                proposals = store.proposals,
            ),
        ),
        context = context,
    )
}
