package dev.aide.host.agent

import dev.aide.client.state.HostClient
import dev.aide.client.state.decidePlan
import dev.aide.domain.AgentRun
import dev.aide.domain.AutonomyMode
import dev.aide.domain.PlanDecision
import dev.aide.domain.RunCommand
import dev.aide.domain.RunState
import dev.aide.domain.TaskStatus
import dev.aide.host.EmbeddedHost
import dev.aide.protocol.ClientMessage
import dev.aide.protocol.HostMessage
import dev.aide.protocol.RequestId
import dev.aide.host.git.GitCliFixture
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * T-1.1 на настоящем сервере, настоящем клиенте и настоящей базе: постановка задачи
 * доходит событием до сессии, подключившийся позже клиент узнаёт состояние запросом,
 * пауза/продолжение/стоп проходят путь клиент → хост → событие, а после перезапуска
 * хоста незавершённый прогон становится прерванным.
 *
 * T-1.18 тем же путём: прогон идёт в ветке задачи `ai/<task-id>`, клиент узнаёт об этом
 * из состояния хоста после переключения, а перезапуск хоста ветку не пересоздаёт.
 */
class AgentRunProtocolTest : AgentRunProtocolTestBase() {

    @Test
    fun `прогресс прогона приходит без ручного запроса, а итог равен длительности и сумме ответов`() {
        // Тело блочное: `= runBlocking { … }` вернул бы не-Unit, и JUnit молча пропустил бы тест.
        runBlocking {
            val model = ProgressModel()
            val host = EmbeddedHost.open(
                databasePath = tempDatabase(),
                models = scripted(model),
                planner = fixedPlanner(1),
            )
            try {
                val (connection, client) = newClient(host, "progress")
                client.start()
                awaitConnected(connection)
                openRepository(client)

                val taskId = client.postTaskApprovingPlan("Почини сборку", AutonomyMode.ASK_BEFORE_CHANGES)
                    .getOrThrow()

                // Модель ещё не ответила: прогон идёт. Ненулевое время в сессии могло попасть
                // туда только событием прогресса — состояние хоста тест не перезапрашивает.
                val progressed = awaitRun(client) {
                    it.taskId == taskId && it.state == RunState.RUNNING && it.elapsedMillis > 0
                }
                assertNotNull(progressed, "прогресс обязан прийти без запроса: ${client.session.value.runs}")

                model.release()
                val finished = awaitRun(client) { it.taskId == taskId && it.state == RunState.FINISHED }
                assertNotNull(finished, "прогон обязан завершиться: ${client.session.value.runs}")

                val finishedAt = assertNotNull(finished.finishedAt, "у завершённого прогона есть finishedAt")
                assertEquals(
                    (finishedAt - finished.startedAt).inWholeMilliseconds,
                    finished.elapsedMillis,
                    "итог по времени — длительность прогона, а не сумма времени ответов модели (T-1.5)",
                )
                // Два ответа по 5 и 7 мк: стоимость складывается по всем вызовам шага (FR-COST-2).
                assertEquals(dev.aide.domain.Cost(amountMicros = 12, known = true), finished.cost)
            } finally {
                host.close()
            }
        }
    }

    @Test
    fun `клиент ставит задачу, получает события и доходит до finished`() = runBlocking {
        val host = EmbeddedHost.open(
            databasePath = tempDatabase(),
            models = scripted(TextModel()),
            planner = fixedPlanner(2),
        )
        try {
            val (connection, client) = newClient(host, "agent")
            client.start()
            awaitConnected(connection)
            openRepository(client)

            val taskId = client.postTaskApprovingPlan("Почини сборку", AutonomyMode.ASK_BEFORE_CHANGES)
                .getOrThrow()

            val finished = awaitRun(client) { it.state == RunState.FINISHED }
            assertNotNull(finished, "прогон обязан дойти до FINISHED, текущие: ${client.session.value.runs}")
            assertEquals(taskId, finished.taskId)
        } finally {
            host.close()
        }
    }

    /**
     * Главный дефект, найденный ревью: на чистой установке (`NotConfiguredLlmClient`)
     * планирование падает, и без статуса задачи пользователь не видел бы вообще ничего.
     */
    @Test
    fun `при ненастроенной модели задача доходит до failed и это видно событием`() = runBlocking {
        val host = EmbeddedHost.open(databasePath = tempDatabase())
        try {
            val (connection, client) = newClient(host, "no-model")
            client.start()
            awaitConnected(connection)

            client.postTask("Почини", AutonomyMode.ASK_BEFORE_CHANGES).getOrThrow()

            val failed = awaitTask(client) { it.status == TaskStatus.FAILED }
            assertNotNull(failed, "отказ обязан дойти событием, текущие: ${client.session.value.tasks}")
            assertEquals("NOT_CONFIGURED", failed.failureReason)
            assertTrue(client.session.value.runs.isEmpty(), "до плана прогон не создаётся")
        } finally {
            host.close()
        }
    }

    @Test
    fun `постановка, стоянка плана, решение и завершение проходят путь клиент — хост — событие`() {
        // T-1.2: до решения прогон стоит в PLANNED и ничего не делает; после подтверждения
        // идёт работа. Модель просит вызов инструмента — тогда «до решения вызовов нет"
        // проверяет именно шлюз, а не отсутствие вызовов у модели как таковое.
        runBlocking {
            val model = ToolFirstModel()
            val host = EmbeddedHost.open(
                databasePath = tempDatabase(),
                models = scripted(model),
                planner = fixedPlanner(1),
            )
            try {
                val (connection, client) = newClient(host, "plan")
                client.start()
                awaitConnected(connection)
                openRepository(client)
                client.postTask("Почини", AutonomyMode.ASK_BEFORE_CHANGES).getOrThrow()

                val planned = awaitRun(client) { it.state == RunState.PLANNED }
                assertNotNull(planned, "прогон обязан показать план и встать на стоянку: ${client.session.value.runs}")
                // Стоянка устойчива: за паузу прогон не сдвинулся и модель не была спрошена.
                delay(STANDSTILL_SETTLE_MILLIS)
                assertEquals(
                    RunState.PLANNED,
                    client.session.value.runs.firstOrNull { it.id == planned.id }?.state,
                    "до решения прогон обязан оставаться в PLANNED",
                )
                assertEquals(0, model.calls.get(), "до решения модель не спрашивают")
                val beforeDecision = client.toolLogClient.toolCalls(
                    dev.aide.protocol.ToolCallScope.Run(planned.id),
                ).getOrThrow()
                assertTrue(beforeDecision.calls.isEmpty(), "до решения вызовов инструментов быть не должно")

                client.decidePlan(planned.id, PlanDecision.Approve).getOrThrow()
                assertNotNull(
                    awaitRun(client) { it.id == planned.id && it.state == RunState.FINISHED },
                    "после решения прогон обязан завершиться: ${client.session.value.runs}",
                )
                // После решения вызов действительно состоялся — иначе «до решения пусто"
                // ничего не доказывало бы: у модели могло не быть вызовов вовсе.
                assertTrue(model.calls.get() > 0, "после решения модель обязана быть спрошена")
                val afterDecision = client.toolLogClient.toolCalls(
                    dev.aide.protocol.ToolCallScope.Run(planned.id),
                ).getOrThrow()
                assertTrue(
                    afterDecision.calls.any { it.tool == FIND_FILES },
                    "после решения вызов инструмента обязан появиться в журнале: ${afterDecision.calls}",
                )
            } finally {
                host.close()
            }
        }
    }

    @Test
    fun `пауза, продолжение и стоп проходят путь клиент — хост — событие`() {
        // Тело блочное: `= runBlocking { … assertNotNull(…) }` вернул бы AgentRun,
        // и JUnit 5 молча не запустил бы тест (класс дефекта из AGENTS.md).
        runBlocking {
            val model = GateModel()
            val host = EmbeddedHost.open(
                databasePath = tempDatabase(),
                models = scripted(model),
                planner = fixedPlanner(2),
            )
            try {
                val (connection, client) = newClient(host, "control")
                client.start()
                awaitConnected(connection)
                openRepository(client)
                client.postTaskApprovingPlan("Почини", AutonomyMode.ASK_BEFORE_CHANGES).getOrThrow()

                val running = awaitRun(client) { it.state == RunState.RUNNING }
                assertNotNull(running, "прогон обязан дойти до RUNNING: ${client.session.value.runs}")

                client.controlRun(running.id, RunCommand.PAUSE).getOrThrow()
                model.release()
                assertNotNull(
                    awaitRun(client) { it.id == running.id && it.state == RunState.PAUSED },
                    "пауза — событием",
                )

                client.controlRun(running.id, RunCommand.RESUME).getOrThrow()
                assertNotNull(
                    awaitRun(client) { it.id == running.id && it.state == RunState.FINISHED },
                    "продолжение — событием",
                )

                // Стоп на новом прогоне: модель снова не отвечает, стоп обязан прервать вызов.
                model.block()
                client.postTaskApprovingPlan("Ещё задача", AutonomyMode.ASK_BEFORE_CHANGES).getOrThrow()
                val secondRun = awaitRun(client) { it.state == RunState.RUNNING && it.id != running.id }
                assertNotNull(secondRun, "второй прогон обязан начаться: ${client.session.value.runs}")

                client.controlRun(secondRun.id, RunCommand.STOP).getOrThrow()
                assertNotNull(
                    awaitRun(client) { it.id == secondRun.id && it.state == RunState.STOPPED },
                    "стоп — событием",
                )
            } finally {
                host.close()
            }
        }
    }

    /**
     * T-1.4: стоп возвращает рабочее дерево к последнему снапшоту прогона **и** правки человека.
     *
     * Проверка сквозная, потому что критерий задачи наблюдаем только здесь: снапшот, `reset`,
     * очистка неотслеживаемого, отложенные правки — это согласие движка, портов адаптеров и git.
     * Дерево начинается грязным: правка отслеживаемого файла и новый файл человека откладываются
     * на время прогона (T-1.59), и стоп обязан вернуть дерево к снапшоту **до** их возврата.
     * Если порядок обратный, `reset --hard` снесёт уже возвращённые правки — тест это и ловит.
     */
    @Test
    fun `стоп возвращает дерево к снапшоту и оставляет правки человека`() {
        runBlocking {
            // Фикстура оставляет изменённый `src/Login.kt` и неотслеживаемый `src/New.kt`.
            val dirtyRepo = GitCliFixture.createRepo(Files.createTempDirectory("aide-stop-dirty-repo"))
            // `build/` игнорируется: файл в таком каталоге создала не работа агента и терять его нельзя.
            dirtyRepo.resolve(".gitignore").writeText("build/\n")
            GitCliFixture.run(listOf("git", "add", ".gitignore"), dirtyRepo)
            GitCliFixture.run(listOf("git", "commit", "-m", "игнорируемое"), dirtyRepo)
            // Неотслеживаемый каталог человека с игнорируемым файлом внутри — ровно тот
            // случай, где `git clean` уносил файл вместе с каталогом (T-1.4, решение 1).
            dirtyRepo.resolve("local").createDirectories()
            dirtyRepo.resolve("local/main.txt").writeText(HUMAN_FILE)
            dirtyRepo.resolve("local/build").createDirectories()
            dirtyRepo.resolve("local/build/art.bin").writeText(IGNORED_ARTEFACT)
            val database = tempDatabase()
            allowWrite(database)
            val host = EmbeddedHost.open(
                databasePath = database,
                models = scripted(StopAfterWritesModel(listOf(FILE to WRITTEN))),
                planner = fixedPlanner(1),
            )
            try {
                val (connection, client) = newClient(host, "stop-dirty")
                client.start()
                awaitConnected(connection)
                assertNotNull(client.openWorkspace(dirtyRepo.toString()), "воркспейс обязан открыться")
                client.postTaskApprovingPlan("Поправь файл", AutonomyMode.ASK_BEFORE_CHANGES).getOrThrow()

                val changed = withTimeoutOrNull(STOP_WAIT_MILLIS) {
                    while (!Files.exists(dirtyRepo.resolve(FILE))) delay(20)
                    true
                }
                assertEquals(true, changed, "агент обязан успеть создать файл до стопа")

                val running = awaitRun(client) { it.state == RunState.RUNNING }
                assertNotNull(running, "прогон обязан идти: ${client.session.value.runs}")
                client.controlRun(running.id, RunCommand.STOP).getOrThrow()
                assertNotNull(
                    awaitRun(client) { it.id == running.id && it.state == RunState.STOPPED },
                    "стоп — событием",
                )
            } finally {
                host.close()
            }

            assertFalse(Files.exists(dirtyRepo.resolve(FILE)), "файл, созданный прогоном, убран")
            assertEquals("master", GitCliFixture.currentBranch(dirtyRepo), "дерево вернулось на ветку человека")
            assertEquals(
                // `local/` git показывает целиком: в каталоге есть и неотслеживаемый файл,
                // и игнорируемый — но неотслеживаемым считается только первый.
                listOf(" M src/Login.kt", "?? local/", "?? src/New.kt"),
                GitCliFixture.porcelainLines(dirtyRepo),
                "дерево совпадает со снапшотом плюс возвращённые правки человека",
            )
            assertEquals(
                "fun login() = \"token\"\n",
                Files.readString(dirtyRepo.resolve("src/Login.kt")),
                "правка человека вернулась на свою ветку, а не потеряна вместе с деревом агента",
            )
            assertEquals(
                IGNORED_ARTEFACT,
                Files.readString(dirtyRepo.resolve("local/build/art.bin")),
                "игнорируемое внутри неотслеживаемого каталога человека уцелело",
            )
            assertEquals(HUMAN_FILE, Files.readString(dirtyRepo.resolve("local/main.txt")), "файл человека вернулся")
        }
    }

    /**
     * T-1.4: стоп возвращает рабочее дерево к последнему снапшоту прогона.
     *
     * Проверка сквозная, потому что критерий задачи наблюдаем только здесь: снапшот, `reset`,
     * очистка неотслеживаемого — это согласие движка, портов адаптеров и git. Правки человека
     * сюда не подмешиваются: репозиторий начинается чистым, и тогда видно именно возврат дерева.
     */
    @Test
    fun `стоп возвращает рабочее дерево к снапшоту прогона`() {
        runBlocking {
            val stopRepo = cleanRepoWithFile()
            val database = tempDatabase()
            allowWrite(database)
            val host = EmbeddedHost.open(
                databasePath = database,
                models = scripted(
                    StopAfterWritesModel(listOf(FILE to WRITTEN, GENERATED to GENERATED_CONTENT)),
                ),
                planner = fixedPlanner(1),
            )
            try {
                val (connection, client) = newClient(host, "stop-restore")
                client.start()
                awaitConnected(connection)
                assertNotNull(client.openWorkspace(stopRepo.toString()), "воркспейс обязан открыться")
                client.postTaskApprovingPlan("Поправь файл", AutonomyMode.ASK_BEFORE_CHANGES).getOrThrow()

                // Ждём самой правки, а не состояния: возврат дерева проверяется на том, что
                // агент успел изменить, — иначе проверка прошла бы и без восстановления.
                val changed = withTimeoutOrNull(STOP_WAIT_MILLIS) {
                    while (
                        Files.readString(stopRepo.resolve(FILE)) != WRITTEN ||
                        !Files.exists(stopRepo.resolve(GENERATED))
                    ) {
                        delay(20)
                    }
                    true
                }
                assertEquals(true, changed, "агент обязан успеть изменить файл и создать новый до стопа")

                val running = awaitRun(client) { it.state == RunState.RUNNING }
                assertNotNull(running, "прогон обязан идти: ${client.session.value.runs}")
                client.controlRun(running.id, RunCommand.STOP).getOrThrow()
                assertNotNull(
                    awaitRun(client) { it.id == running.id && it.state == RunState.STOPPED },
                    "стоп — событием",
                )
            } finally {
                host.close()
            }

            assertEquals(
                CONTENT,
                Files.readString(stopRepo.resolve(FILE)),
                "правка агента откачена к снапшоту: репозиторий оставлен в его состоянии",
            )
            assertFalse(Files.exists(stopRepo.resolve(GENERATED)), "файл, созданный прогоном, убран")
            assertEquals(
                emptyList(),
                GitCliFixture.porcelainLines(stopRepo),
                "после стопа рабочее дерево совпадает со снапшотом",
            )
        }
    }

    @Test
    fun `подключившийся позже клиент узнаёт состояние агента запросом`() = runBlocking {
        val host = EmbeddedHost.open(
            databasePath = tempDatabase(),
            models = scripted(TextModel()),
            planner = fixedPlanner(1),
        )
        try {
            val (firstConnection, first) = newClient(host, "early")
            first.start()
            awaitConnected(firstConnection)
            openRepository(first)
            first.postTaskApprovingPlan("Почини", AutonomyMode.ASK_BEFORE_CHANGES).getOrThrow()
            assertNotNull(awaitRun(first) { it.state == RunState.FINISHED })

            // Второй клиент не видел ни одного события: состояние он получает запросом.
            val (secondConnection, second) = newClient(host, "late")
            second.start()
            awaitConnected(secondConnection)
            second.agentStatus().getOrThrow()

            assertTrue(
                second.session.value.runs.any { it.state == RunState.FINISHED },
                "снимок отдаёт прогоны: ${second.session.value.runs}",
            )
            assertEquals(1, second.session.value.tasks.size, "снимок отдаёт задачи")
        } finally {
            host.close()
        }
    }

    @Test
    fun `повтор PostTask с тем же идентификатором не создаёт вторую задачу`() = runBlocking {
        val host = EmbeddedHost.open(
            databasePath = tempDatabase(),
            models = scripted(TextModel()),
            planner = fixedPlanner(1),
        )
        try {
            val (connection, client) = newClient(host, "dedup")
            client.start()
            awaitConnected(connection)
            openRepository(client)

            val requestId = RequestId("post-dup")
            val post = ClientMessage.PostTask(requestId, "Почини", AutonomyMode.ASK_BEFORE_CHANGES)
            val first = connection.request(post)
            val second = connection.request(post)
            assertIs<HostMessage.TaskPosted>(first)
            assertEquals(first, second, "повтор обязан вернуть тот же ответ")

            client.agentStatus().getOrThrow()
            assertEquals(1, client.session.value.tasks.size, "повтор не создаёт вторую задачу")
        } finally {
            host.close()
        }
    }

    @Test
    fun `после перезапуска хоста незавершённый прогон становится interrupted`() = runBlocking {
        val database = tempDatabase()
        val firstHost = EmbeddedHost.open(
            databasePath = database,
            models = scripted(BlockingModel()),
            planner = fixedPlanner(1),
        )
        val interruptedId = try {
            val (connection, client) = newClient(firstHost, "before")
            client.start()
            awaitConnected(connection)
            openRepository(client)
            client.postTaskApprovingPlan("долгая задача", AutonomyMode.ASK_BEFORE_CHANGES).getOrThrow()

            val running = awaitRun(client) { it.state == RunState.RUNNING }
            assertNotNull(running, "прогон обязан дойти до RUNNING: ${client.session.value.runs}")
            running.id
        } finally {
            firstHost.close()
        }

        // Тот же файл базы: прогон остался незавершённым, и новый хост обязан это заметить.
        val secondHost = EmbeddedHost.open(
            databasePath = database,
            models = scripted(TextModel()),
            planner = fixedPlanner(1),
        )
        try {
            val (connection, client) = newClient(secondHost, "after")
            client.start()
            awaitConnected(connection)
            client.agentStatus().getOrThrow()
            val restored = client.session.value.runs.single { it.id == interruptedId }

            assertEquals(RunState.INTERRUPTED, restored.state)
            assertNotNull(restored.finishedAt)
            assertEquals("host_restart", restored.interruptReason)
        } finally {
            secondHost.close()
        }
    }

    @Test
    fun `прогон идёт в ветке задачи, а после него дерево возвращается на базовую`() = runBlocking {
        val model = GateModel()
        val host = EmbeddedHost.open(
            databasePath = tempDatabase(),
            models = scripted(model),
            planner = fixedPlanner(1),
        )
        try {
            val (connection, client) = newClient(host, "branch")
            client.start()
            awaitConnected(connection)
            openRepository(client)

            assertEquals("master", awaitBranch(client, "master"), "состояние открытого репозитория доходит до клиента")
            val headBefore = headOfRepo()

            val taskId = client.postTaskApprovingPlan("Почини сборку", AutonomyMode.ASK_BEFORE_CHANGES)
                .getOrThrow()
            val taskBranch = "ai/${taskId.value}"

            // Модель ждёт разрешения, то есть прогон ещё идёт: ветка задачи видна в шапке
            // потому, что хост разослал событие о смене воркспейса после переключения (T-1.18).
            assertEquals(taskBranch, awaitBranch(client, taskBranch), "шапка обязана показать ветку задачи")
            assertEquals(taskBranch, GitCliFixture.currentBranch(repo.root), "прогон идёт в ветке задачи")
            model.release()
            assertNotNull(awaitRun(client) { it.state == RunState.FINISHED }, "прогон обязан завершиться")

            // T-1.59: дерево возвращается на ветку пользователя вместе с его правками, и шапка
            // узнаёт об этом из события — иначе она осталась бы на ветке агента.
            assertEquals("master", awaitBranch(client, "master"), "шапка видит возврат на базовую ветку")
            assertEquals("master", GitCliFixture.currentBranch(repo.root), "репозиторий вернулся на базовую ветку")
            assertEquals(headBefore, headOfRepo(), "ветка создана от HEAD: сам HEAD не сдвинулся")
            assertTrue(refOf(taskBranch).isNotEmpty(), "ветка задачи осталась в репозитории")
            assertEquals(
                "master",
                assertNotNull(awaitTask(client) { it.id == taskId }).baseBranch,
                "базовая ветка уезжает клиенту вместе с задачей",
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun `после перезапуска хоста ветка задачи на месте и заново не создаётся`() = runBlocking {
        val database = tempDatabase()
        val firstHost = EmbeddedHost.open(
            databasePath = database,
            models = scripted(TextModel()),
            planner = fixedPlanner(1),
        )
        val started = try {
            val (connection, client) = newClient(firstHost, "before-restart")
            client.start()
            awaitConnected(connection)
            openRepository(client)
            val taskId = client.postTaskApprovingPlan("Почини сборку", AutonomyMode.ASK_BEFORE_CHANGES)
                .getOrThrow()
            assertNotNull(awaitRun(client) { it.state == RunState.FINISHED })
            // T-1.59: после прогона дерево вернулось на базовую ветку, а ветка задачи осталась.
            assertEquals("master", awaitBranch(client, "master"))
            taskId to refOf("ai/${taskId.value}")
        } finally {
            firstHost.close()
        }
        val (taskId, refBeforeRestart) = started

        // Тот же файл базы: ветка и запись о задаче лежат в репозитории и в базе, а не
        // в памяти хоста, поэтому перезапуск не создаёт ветку заново (T-1.18).
        val secondHost = EmbeddedHost.open(
            databasePath = database,
            models = scripted(TextModel()),
            planner = fixedPlanner(1),
        )
        try {
            val (connection, client) = newClient(secondHost, "after-restart")
            client.start()
            awaitConnected(connection)
            openRepository(client)
            client.agentStatus().getOrThrow()

            val restored = client.session.value.tasks.single { it.id == taskId }
            assertEquals("ai/${taskId.value}", restored.branch)
            assertEquals("master", restored.baseBranch, "записанная база переживает перезапуск хоста")
            assertEquals("master", awaitBranch(client, "master"), "перезапуск не оставляет дерево в ветке агента")
            assertEquals(refBeforeRestart, refOf("ai/${taskId.value}"), "ref ветки не пересоздан")
        } finally {
            secondHost.close()
        }
    }
}
