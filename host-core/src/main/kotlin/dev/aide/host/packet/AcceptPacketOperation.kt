package dev.aide.host.packet

import dev.aide.domain.AgentRun
import dev.aide.domain.ChangePacket
import dev.aide.domain.ClientPlatform
import dev.aide.domain.DecisionScope
import dev.aide.domain.DecisionValue
import dev.aide.domain.PacketId
import dev.aide.domain.PacketStatus
import dev.aide.domain.ReviewDecision
import dev.aide.domain.RunId
import dev.aide.domain.RunState
import dev.aide.domain.TaskId
import dev.aide.host.git.GitAccessException
import dev.aide.host.git.GitRepository
import dev.aide.host.git.MergeOutcome
import dev.aide.host.git.SnapshotOutcome
import dev.aide.host.git.snapshotRefName
import dev.aide.host.store.ChangePacketStore
import dev.aide.host.store.DecisionStore
import dev.aide.host.store.RunStore
import dev.aide.host.store.TaskStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/**
 * Принятие пакета изменений целиком как мерж ветки задачи в базовую (T-1.20).
 *
 * Операция не меняет пакет: факт принятия записывается в [DecisionStore]. Конфликт
 * мержа — типизированный отказ без записи решения, чтобы пакет остался непринятым.
 *
 * Принятие сериализуется ([acceptMutex]): два параллельных вызова не могут одновременно
 * пройти проверку `hasAcceptedDecision` и оба выполнить мерж. Кроме того, мерж запрещён,
 * если у задачи пакета есть активный прогон (PLANNED/RUNNING/PAUSED): иначе принятие может
 * забрать коммиты, которые агент пишет прямо сейчас.
 */
class AcceptPacketOperation(
    private val packets: ChangePacketStore,
    private val decisions: DecisionStore,
    private val tasks: TaskStore,
    private val runs: RunStore,
    private val clock: () -> Instant = Clock.System::now,
) {

    private val acceptMutex = Mutex()

    /**
     * Принимает последнюю ревизию пакета [packetId] в [git]-репозитории открытого воркспейса.
     *
     * Перед мержем создаётся снапшот базовой ветки с меткой `accept-<packetId>`: принятие —
     * действие пользователя, и откат к состоянию до него обязан быть возможен (§ 11.3).
     *
     * Возвращает [AcceptPacketOutcome.TaskHasActiveRun], если у задачи есть прогон в состоянии
     * [RunState.PLANNED], [RunState.RUNNING] или [RunState.PAUSED].
     */
    suspend fun accept(
        packetId: PacketId,
        git: GitRepository,
        platform: ClientPlatform,
    ): AcceptPacketOutcome =
        acceptMutex.withLock {
            val packet = loadLatestPacket(packetId) ?: return@withLock AcceptPacketOutcome.NotFound
            when (val validation = validateAndResolveBase(packet)) {
                is ValidationResult.Error -> validation.outcome
                is ValidationResult.Ok -> mergePacket(git, packet, validation.baseBranch, platform)
            }
        }

    private fun validateAndResolveBase(packet: ChangePacket): ValidationResult = when {
        packet.status != PacketStatus.AWAITING_REVIEW ->
            ValidationResult.Error(
                AcceptPacketOutcome.Invalid("пакет не ожидает ревью: ${packet.status}"),
            )

        hasAcceptedDecision(packet) ->
            ValidationResult.Error(AcceptPacketOutcome.Invalid("пакет уже принят"))

        else -> {
            val activeRun = findActiveRun(packet.taskId)
            if (activeRun != null) {
                ValidationResult.Error(
                    AcceptPacketOutcome.TaskHasActiveRun(activeRun.id, activeRun.state),
                )
            } else {
                val task = tasks.load(packet.taskId)
                when {
                    task == null -> ValidationResult.Error(
                        AcceptPacketOutcome.Internal("задача ${packet.taskId.value} не найдена"),
                    )

                    task.baseBranch == null -> ValidationResult.Error(
                        AcceptPacketOutcome.Internal("у задачи не задана базовая ветка"),
                    )

                    else -> {
                        val baseBranch = requireNotNull(task.baseBranch)
                        ValidationResult.Ok(baseBranch)
                    }
                }
            }
        }
    }

    private fun findActiveRun(taskId: TaskId): AgentRun? =
        runs.byTask(taskId).firstOrNull { it.state in ACTIVE_RUN_STATES }

    private fun mergePacket(
        git: GitRepository,
        packet: ChangePacket,
        baseBranch: String,
        platform: ClientPlatform,
    ): AcceptPacketOutcome {
        val snapshotRef = snapshotRefName(clock().toEpochMilliseconds(), "accept-${packet.id.value}")
        if (git.createSnapshot(snapshotRef) != SnapshotOutcome.Created) {
            return AcceptPacketOutcome.Internal("не удалось создать снапшот")
        }
        return mergeAndSaveDecision(git, packet, baseBranch, platform)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun mergeAndSaveDecision(
        git: GitRepository,
        packet: ChangePacket,
        baseBranch: String,
        platform: ClientPlatform,
    ): AcceptPacketOutcome {
        val merge = try {
            git.merges.merge(packet.branch, baseBranch, packet.mergeMessage())
        } catch (error: GitAccessException) {
            return AcceptPacketOutcome.Internal("ошибка доступа к git: ${error.message}")
        }
        return when (merge) {
            is MergeOutcome.Merged -> {
                saveDecision(packet, platform)
                AcceptPacketOutcome.Accepted(merge.mergeCommit)
            }

            is MergeOutcome.AlreadyUpToDate -> {
                saveDecision(packet, platform)
                AcceptPacketOutcome.Accepted(merge.head)
            }

            is MergeOutcome.Conflicted -> AcceptPacketOutcome.MergeConflict(merge.paths)
            is MergeOutcome.Refused -> AcceptPacketOutcome.Internal("мерж отклонён: ${merge.reason}")
        }
    }

    private fun loadLatestPacket(packetId: PacketId): ChangePacket? {
        val revision = packets.latestRevision(packetId)
        if (revision == 0) return null
        return packets.load(packetId, revision)
    }

    private fun hasAcceptedDecision(packet: ChangePacket): Boolean =
        decisions.forPacket(packet.id, packet.revision).any { it.value == DecisionValue.ACCEPTED }

    private fun saveDecision(packet: ChangePacket, platform: ClientPlatform) {
        decisions.save(
            ReviewDecision(
                packetId = packet.id,
                packetRevision = packet.revision,
                scope = DecisionScope.PACKET,
                targetHunkId = null,
                value = DecisionValue.ACCEPTED,
                clientPlatform = platform,
                decidedAt = clock(),
            ),
        )
    }
}

/** Результат валидации пакета: либо базовая ветка, либо отказ. */
private sealed interface ValidationResult {

    /** Валидация прошла; [baseBranch] — ветка, в которую мержить. */
    data class Ok(val baseBranch: String) : ValidationResult

    /** Валидация не прошла; [outcome] — что вернуть вызывающему коду. */
    data class Error(val outcome: AcceptPacketOutcome) : ValidationResult
}

/** Чем закончилось принятие пакета. */
sealed interface AcceptPacketOutcome {

    /** Мерж выполнен; [mergeCommit] — полный хеш созданного merge-коммита. */
    data class Accepted(val mergeCommit: String) : AcceptPacketOutcome

    /** Пакет не найден. */
    data object NotFound : AcceptPacketOutcome

    /** Пакет уже принят или иначе не может быть принят повторно; [reason] поясняет. */
    data class Invalid(val reason: String) : AcceptPacketOutcome

    /** У задачи пакета есть активный прогон; мерж запрещён, пока прогон не завершится. */
    data class TaskHasActiveRun(val runId: RunId, val state: RunState) : AcceptPacketOutcome

    /** Мерж привёл к конфликту; [paths] — конфликтующие пути, отсортированные по алфавиту. */
    data class MergeConflict(val paths: List<String>) : AcceptPacketOutcome

    /** Внутренняя ошибка хоста; [message] — для лога, не для показа пользователю напрямую. */
    data class Internal(val message: String) : AcceptPacketOutcome
}

private val ACTIVE_RUN_STATES = setOf(RunState.PLANNED, RunState.RUNNING, RunState.PAUSED)

private fun ChangePacket.mergeMessage(): String = "Принят пакет: $title"
