package dev.aide.host.agent

import dev.aide.agent.AgentRunEngine
import dev.aide.agent.UnknownRunException
import dev.aide.domain.ClientPlatform
import dev.aide.domain.normalizeGroupLabel
import dev.aide.host.server.ClientMessageHandler
import dev.aide.host.store.ChangePacketStore
import dev.aide.host.store.PacketGroupOverrideStore
import dev.aide.host.store.RunStore
import dev.aide.host.store.TaskStore
import dev.aide.protocol.ClientMessage
import dev.aide.protocol.HostMessage
import dev.aide.protocol.ProtocolError
import dev.aide.protocol.RequestId
import dev.aide.protocol.requestIdOrNull

/**
 * Обработчик сообщений агента (T-1.1, T-1.27).
 *
 * Отдельная группа рядом со `StageZeroHandler`, а не внутри него: репозиторий и
 * агент — разные поводы меняться (О-1). Запросы отвечают сразу, работа идёт в
 * воркере хоста, а состояние приходит клиенту событиями (решение 1).
 */
class AgentRunHandler(
    private val engine: AgentRunEngine,
    private val runs: RunStore,
    private val tasks: TaskStore,
    private val packets: ChangePacketStore,
    private val packetGroupOverrides: PacketGroupOverrideStore,
) : ClientMessageHandler {

    override suspend fun handle(message: ClientMessage, platform: ClientPlatform): HostMessage = when (message) {
        is ClientMessage.PostTask -> HostMessage.TaskPosted(
            requestId = message.requestId,
            taskId = engine.postTask(
                message.prompt,
                message.mode,
                message.safeVolumeThresholdLines,
            ),
        )

        is ClientMessage.AgentStatus -> HostMessage.AgentSnapshot(
            requestId = message.requestId,
            runs = runs.all(),
            tasks = tasks.all(),
            packets = packets.all(),
            groupOverrides = packetGroupOverrides.all(),
        )

        is ClientMessage.RunControl -> control(message)

        is ClientMessage.PlanDecision -> decide(message)

        is ClientMessage.SetPacketGroup -> setPacketGroup(message)

        // «Чужое» сообщение сюда попадает только из-за ошибки маршрутизации; отвечаем
        // его же идентификатором, иначе клиент ждал бы ответа до таймаута.
        else -> HostMessage.Failure(
            requestId = message.requestIdOrNull ?: RequestId("agent"),
            error = ProtocolError.Internal("AgentRunHandler получил сообщение другого вида"),
        )
    }

    /** Неизвестный прогон — типизированная ошибка, а не молчание (решение: control). */
    private fun control(message: ClientMessage.RunControl): HostMessage = try {
        engine.control(message.runId, message.command)
        HostMessage.RunControlled(message.requestId, message.runId)
    } catch (error: UnknownRunException) {
        HostMessage.Failure(message.requestId, ProtocolError.NotFound("прогон ${error.runId.value}"))
    }

    /** Решение по плану принято движком; смена состояния прогона придёт клиенту событием (T-1.2). */
    private fun decide(message: ClientMessage.PlanDecision): HostMessage = try {
        engine.decidePlan(message.runId, message.decision)
        HostMessage.PlanDecided(message.requestId, message.runId)
    } catch (error: UnknownRunException) {
        HostMessage.Failure(message.requestId, ProtocolError.NotFound("прогон ${error.runId.value}"))
    }

    /**
     * Ручное переопределение семантической группы пакета задачи (T-1.27).
     *
     * Несуществующая задача → [ProtocolError.NotFound]; мусорная метка → [ProtocolError.Invalid];
     * null снимает переопределение. Пакет остаётся неизменным: override хранится отдельно.
     */
    private fun setPacketGroup(message: ClientMessage.SetPacketGroup): HostMessage {
        val task = tasks.load(message.taskId)
        return if (task == null) {
            HostMessage.Failure(
                message.requestId,
                ProtocolError.NotFound("задача ${message.taskId.value}"),
            )
        } else when (message.group) {
            null -> {
                packetGroupOverrides.delete(task.id)
                HostMessage.PacketGroupSet(message.requestId, task.id)
            }
            else -> {
                val normalized = normalizeGroupLabel(message.group)
                if (normalized == null) {
                    HostMessage.Failure(
                        message.requestId,
                        ProtocolError.Invalid("группа '${message.group}' не прошла нормализацию"),
                    )
                } else {
                    packetGroupOverrides.upsert(task.id, normalized)
                    HostMessage.PacketGroupSet(message.requestId, task.id)
                }
            }
        }
    }
}
