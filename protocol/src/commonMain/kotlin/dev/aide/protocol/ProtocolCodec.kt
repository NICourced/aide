// CBOR и бинарные encodeToByteArray/decodeFromByteArray помечены в kotlinx.serialization
// экспериментальными; opt-in нужен и объявлениям уровня файла (cbor, envelope, decode),
// которым не достаётся аннотация объекта.
@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package dev.aide.protocol

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.Cbor

/** Транспортный конверт: имя типа плюс полезная нагрузка в CBOR. */
@Serializable
internal data class WireEnvelope(
    /** Имя типа сообщения. */
    val type: String,
    /** Полезная нагрузка. */
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is WireEnvelope && type == other.type && payload.contentEquals(other.payload))

    override fun hashCode(): Int = 31 * type.hashCode() + payload.contentHashCode()
}

/** Результат разбора сообщения. */
sealed interface DecodeResult<out T> {

    /** Сообщение разобрано. */
    data class Message<T>(val message: T) : DecodeResult<T>

    /** Сообщение пропущено: неизвестный тип или неразобранная нагрузка. Клиент продолжает работу. */
    data class Ignored(val rawType: String?, val reason: String) : DecodeResult<Nothing>
}

/** Имена типов сообщений клиента. */
object ClientMessageType {
    const val HELLO = "hello"
    const val OPEN_WORKSPACE = "openWorkspace"
    const val FILE_TREE = "fileTree"
    const val FILE_CONTENT = "fileContent"
    const val DIFF_CONTEXT_REQUEST = "diffContextRequest"
    const val HOST_STATE = "hostState"
    const val POST_TASK = "postTask"
    const val AGENT_STATUS = "agentStatus"
    const val RUN_CONTROL = "runControl"
    const val PLAN_DECISION = "planDecision"
    const val AGENT_CONFIG_REQUEST = "agentConfigRequest"
    const val SAVE_AGENT_CONFIG = "saveAgentConfig"
    const val CHECK_MODEL = "checkModel"
    const val SET_MODEL_SECRET = "setModelSecret"
    const val DELETE_MODEL_SECRET = "deleteModelSecret"
    const val MODEL_SECRETS = "modelSecrets"
    const val TOOL_CALLS = "toolCalls"
    const val TOOL_CALL_DETAIL = "toolCallDetail"
    const val APPROVAL_ANSWER = "approvalAnswer"
    const val PENDING_APPROVALS = "pendingApprovals"
    const val SNAPSHOT_LIST = "snapshotList"
    const val SNAPSHOT_PREVIEW_REQUEST = "snapshotPreviewRequest"
    const val SNAPSHOT_REVERT = "snapshotRevert"
    const val SET_PACKET_GROUP = "setPacketGroup"
    const val ACCEPT_PACKET = "acceptPacket"
}

/** Имена типов сообщений хоста. */
object HostMessageType {
    const val HELLO = "hello"
    const val WORKSPACE_OPENED = "workspaceOpened"
    const val TREE = "tree"
    const val CONTENT = "content"
    const val DIFF_CONTEXT_RESPONSE = "diffContextResponse"
    const val STATE = "state"
    const val FAILURE = "failure"
    const val INCOMPATIBLE = "incompatible"
    const val TASK_POSTED = "taskPosted"
    const val AGENT_SNAPSHOT = "agentSnapshot"
    const val RUN_CONTROLLED = "runControlled"
    const val PLAN_DECIDED = "planDecided"
    const val AGENT_CONFIG_SNAPSHOT = "agentConfigSnapshot"
    const val AGENT_CONFIG_SAVED = "agentConfigSaved"
    const val MODEL_CHECK_RESULT = "modelCheckResult"
    const val MODEL_SECRET_CHANGED = "modelSecretChanged"
    const val MODEL_SECRETS_SNAPSHOT = "modelSecretsSnapshot"
    const val TOOL_CALL_PAGE = "toolCallPage"
    const val TOOL_CALL_CONTENT = "toolCallContent"
    const val EVENT = "event"
    const val APPROVAL_ANSWERED = "approvalAnswered"
    const val PENDING_APPROVALS_SNAPSHOT = "pendingApprovalsSnapshot"
    const val SNAPSHOT_LIST_RESPONSE = "snapshotListResponse"
    const val SNAPSHOT_PREVIEW_RESPONSE = "snapshotPreviewResponse"
    const val SNAPSHOT_REVERTED = "snapshotReverted"
    const val PACKET_GROUP_SET = "packetGroupSet"
    const val PACKET_ACCEPTED = "packetAccepted"
}

/**
 * Бинарный кодек протокола (§ 8.4). Формат — CBOR.
 *
 * Неизвестный тип сообщения не бросает исключение наружу: он возвращается как
 * [DecodeResult.Ignored], чтобы вызывающая сторона записала его в лог и продолжила работу.
 *
 * CBOR и бинарные `encodeToByteArray`/`decodeFromByteArray` помечены в kotlinx.serialization
 * экспериментальными — отсюда opt-in на весь файл.
 *
 * Сборка конверта (`envelope`) намеренно `internal`: это деталь реализации кодека, а не часть
 * контракта протокола. Публично сообщение задаётся парой `encode`/`decode…Message`.
 *
 * Таблицы разбиты по владельцу сообщения — этап 0, агент, настройки моделей, — как и
 * обработчики хоста: одна плоская таблица на все типы упирается в порог сложности, а её
 * разбиение по поводам меняться не отнимает ничего, кроме одной лишней функции. Верхний
 * `when` при кодировании остаётся исчерпывающим: новый тип сообщения не соберётся, пока
 * его не отнесут к группе.
 */
@OptIn(ExperimentalSerializationApi::class)
object ProtocolCodec {

    /** Кодирует сообщение клиента; полнота таблицы гарантируется исчерпывающим `when`. */
    fun encode(message: ClientMessage): ByteArray = when (message) {
        is ClientMessage.Hello, is ClientMessage.OpenWorkspace, is ClientMessage.FileTree,
        is ClientMessage.FileContent, is ClientMessage.DiffContextRequest,
        is ClientMessage.HostState, is ClientMessage.AcceptPacket -> encodeStageZero(message)

        is ClientMessage.PostTask, is ClientMessage.AgentStatus, is ClientMessage.RunControl,
        is ClientMessage.PlanDecision -> encodeAgent(message)

        is ClientMessage.AgentConfigRequest, is ClientMessage.SaveAgentConfig, is ClientMessage.CheckModel ->
            encodeModelConfig(message)

        is ClientMessage.SetModelSecret, is ClientMessage.DeleteModelSecret, is ClientMessage.ModelSecrets ->
            encodeModelSecrets(message)

        is ClientMessage.ToolCalls, is ClientMessage.ToolCallDetail -> encodeToolLog(message)

        is ClientMessage.ApprovalAnswer, is ClientMessage.PendingApprovals -> encodeAgent(message)

        is ClientMessage.SnapshotList, is ClientMessage.SnapshotPreviewRequest,
        is ClientMessage.SnapshotRevert -> encodeSnapshots(message)

        is ClientMessage.SetPacketGroup -> encodeAgent(message)
    }

    /** Кодирует сообщение хоста; полнота таблицы гарантируется исчерпывающим `when`. */
    fun encode(message: HostMessage): ByteArray = when (message) {
        is HostMessage.Hello, is HostMessage.WorkspaceOpened, is HostMessage.Tree, is HostMessage.Content,
        is HostMessage.DiffContextResponse, is HostMessage.State, is HostMessage.Failure,
        is HostMessage.Incompatible, is HostMessage.Event, is HostMessage.PacketAccepted ->
            encodeStageZero(message)

        is HostMessage.TaskPosted, is HostMessage.AgentSnapshot, is HostMessage.RunControlled,
        is HostMessage.PlanDecided -> encodeAgent(message)

        is HostMessage.AgentConfigSnapshot, is HostMessage.AgentConfigSaved, is HostMessage.ModelCheckResult ->
            encodeModelConfig(message)

        is HostMessage.ModelSecretChanged, is HostMessage.ModelSecretsSnapshot -> encodeModelSecrets(message)

        is HostMessage.ToolCallPage, is HostMessage.ToolCallContent -> encodeToolLog(message)

        is HostMessage.ApprovalAnswered, is HostMessage.PendingApprovalsSnapshot -> encodeAgent(message)

        is HostMessage.SnapshotListResponse, is HostMessage.SnapshotPreviewResponse,
        is HostMessage.SnapshotReverted -> encodeSnapshots(message)

        is HostMessage.PacketGroupSet -> encodeAgent(message)
    }

    fun decodeClientMessage(bytes: ByteArray): DecodeResult<ClientMessage> {
        val env = readEnvelope(bytes) ?: return DecodeResult.Ignored(null, "конверт не разобран")
        return decodeStageZeroClient(env)
            ?: decodeAgentClient(env)
            ?: decodeModelConfigClient(env)
            ?: decodeModelSecretsClient(env)
            ?: decodeToolLogClient(env)
            ?: decodeSnapshotsClient(env)
            ?: DecodeResult.Ignored(env.type, "неизвестный тип сообщения клиента")
    }

    fun decodeHostMessage(bytes: ByteArray): DecodeResult<HostMessage> {
        val env = readEnvelope(bytes) ?: return DecodeResult.Ignored(null, "конверт не разобран")
        return decodeStageZeroHost(env)
            ?: decodeAgentHost(env)
            ?: decodeModelConfigHost(env)
            ?: decodeModelSecretsHost(env)
            ?: decodeToolLogHost(env)
            ?: decodeSnapshotsHost(env)
            ?: DecodeResult.Ignored(env.type, "неизвестный тип сообщения хоста")
    }

    /** Возвращает имя типа из сырых байтов, не разбирая нагрузку; null, если конверт нечитаем. */
    fun peekType(bytes: ByteArray): String? = readEnvelope(bytes)?.type
}

private val cbor = Cbor {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/** Собирает конверт, который клиент или хост может прочитать, даже не зная тип сообщения. */
internal fun <T> envelope(type: String, serializer: SerializationStrategy<T>, value: T): ByteArray =
    cbor.encodeToByteArray(
        WireEnvelope.serializer(),
        WireEnvelope(type, cbor.encodeToByteArray(serializer, value)),
    )

private fun readEnvelope(bytes: ByteArray): WireEnvelope? =
    runCatching { cbor.decodeFromByteArray(WireEnvelope.serializer(), bytes) }.getOrNull()

/** Разбирает нагрузку одного типа; неразобранная нагрузка пропускается, а не роняет разбор. */
internal fun <T> decode(env: WireEnvelope, serializer: DeserializationStrategy<T>): DecodeResult<T> =
    runCatching { cbor.decodeFromByteArray(serializer, env.payload) }.fold(
        onSuccess = { DecodeResult.Message(it) },
        onFailure = { DecodeResult.Ignored(env.type, "полезная нагрузка не разобрана: ${it.message}") },
    )

/** Сообщение не отнесено к группе: так выглядит только ошибка в самой таблице. */
internal fun wrongGroup(message: Any): Nothing =
    error("Сообщение не отнесено к группе кодировщика: ${message::class.simpleName}")

// ——— Этап 0: репозиторий, ФС, состояние хоста ———

private fun encodeStageZero(message: ClientMessage): ByteArray = when (message) {
    is ClientMessage.Hello -> envelope(ClientMessageType.HELLO, ClientMessage.Hello.serializer(), message)
    is ClientMessage.OpenWorkspace ->
        envelope(ClientMessageType.OPEN_WORKSPACE, ClientMessage.OpenWorkspace.serializer(), message)

    is ClientMessage.FileTree ->
        envelope(ClientMessageType.FILE_TREE, ClientMessage.FileTree.serializer(), message)

    is ClientMessage.FileContent ->
        envelope(ClientMessageType.FILE_CONTENT, ClientMessage.FileContent.serializer(), message)

    is ClientMessage.DiffContextRequest ->
        envelope(ClientMessageType.DIFF_CONTEXT_REQUEST, ClientMessage.DiffContextRequest.serializer(), message)

    is ClientMessage.HostState ->
        envelope(ClientMessageType.HOST_STATE, ClientMessage.HostState.serializer(), message)

    is ClientMessage.AcceptPacket ->
        envelope(ClientMessageType.ACCEPT_PACKET, ClientMessage.AcceptPacket.serializer(), message)

    else -> wrongGroup(message)
}

private fun encodeStageZero(message: HostMessage): ByteArray = when (message) {
    is HostMessage.Hello -> envelope(HostMessageType.HELLO, HostMessage.Hello.serializer(), message)
    is HostMessage.WorkspaceOpened ->
        envelope(HostMessageType.WORKSPACE_OPENED, HostMessage.WorkspaceOpened.serializer(), message)

    is HostMessage.Tree -> envelope(HostMessageType.TREE, HostMessage.Tree.serializer(), message)
    is HostMessage.Content -> envelope(HostMessageType.CONTENT, HostMessage.Content.serializer(), message)
    is HostMessage.DiffContextResponse ->
        envelope(HostMessageType.DIFF_CONTEXT_RESPONSE, HostMessage.DiffContextResponse.serializer(), message)

    is HostMessage.State -> envelope(HostMessageType.STATE, HostMessage.State.serializer(), message)
    is HostMessage.Failure -> envelope(HostMessageType.FAILURE, HostMessage.Failure.serializer(), message)
    is HostMessage.Incompatible ->
        envelope(HostMessageType.INCOMPATIBLE, HostMessage.Incompatible.serializer(), message)

    is HostMessage.Event -> envelope(HostMessageType.EVENT, HostMessage.Event.serializer(), message)

    is HostMessage.PacketAccepted ->
        envelope(HostMessageType.PACKET_ACCEPTED, HostMessage.PacketAccepted.serializer(), message)

    else -> wrongGroup(message)
}

private fun decodeStageZeroClient(env: WireEnvelope): DecodeResult<ClientMessage>? = when (env.type) {
    ClientMessageType.HELLO -> decode(env, ClientMessage.Hello.serializer())
    ClientMessageType.OPEN_WORKSPACE -> decode(env, ClientMessage.OpenWorkspace.serializer())
    ClientMessageType.FILE_TREE -> decode(env, ClientMessage.FileTree.serializer())
    ClientMessageType.FILE_CONTENT -> decode(env, ClientMessage.FileContent.serializer())
    ClientMessageType.DIFF_CONTEXT_REQUEST -> decode(env, ClientMessage.DiffContextRequest.serializer())
    ClientMessageType.HOST_STATE -> decode(env, ClientMessage.HostState.serializer())
    ClientMessageType.ACCEPT_PACKET -> decode(env, ClientMessage.AcceptPacket.serializer())
    else -> null
}

private fun decodeStageZeroHost(env: WireEnvelope): DecodeResult<HostMessage>? = when (env.type) {
    HostMessageType.HELLO -> decode(env, HostMessage.Hello.serializer())
    HostMessageType.WORKSPACE_OPENED -> decode(env, HostMessage.WorkspaceOpened.serializer())
    HostMessageType.TREE -> decode(env, HostMessage.Tree.serializer())
    HostMessageType.CONTENT -> decode(env, HostMessage.Content.serializer())
    HostMessageType.DIFF_CONTEXT_RESPONSE -> decode(env, HostMessage.DiffContextResponse.serializer())
    HostMessageType.STATE -> decode(env, HostMessage.State.serializer())
    HostMessageType.FAILURE -> decode(env, HostMessage.Failure.serializer())
    HostMessageType.INCOMPATIBLE -> decode(env, HostMessage.Incompatible.serializer())
    HostMessageType.EVENT -> decode(env, HostMessage.Event.serializer())
    HostMessageType.PACKET_ACCEPTED -> decode(env, HostMessage.PacketAccepted.serializer())
    else -> null
}

// ——— Агент: постановка задачи, состояния, управление прогоном ———

private fun encodeAgent(message: ClientMessage): ByteArray = when (message) {
    is ClientMessage.PostTask ->
        envelope(ClientMessageType.POST_TASK, ClientMessage.PostTask.serializer(), message)

    is ClientMessage.AgentStatus ->
        envelope(ClientMessageType.AGENT_STATUS, ClientMessage.AgentStatus.serializer(), message)

    is ClientMessage.RunControl ->
        envelope(ClientMessageType.RUN_CONTROL, ClientMessage.RunControl.serializer(), message)

    is ClientMessage.PlanDecision ->
        envelope(ClientMessageType.PLAN_DECISION, ClientMessage.PlanDecision.serializer(), message)

    is ClientMessage.ApprovalAnswer ->
        envelope(ClientMessageType.APPROVAL_ANSWER, ClientMessage.ApprovalAnswer.serializer(), message)

    is ClientMessage.PendingApprovals ->
        envelope(ClientMessageType.PENDING_APPROVALS, ClientMessage.PendingApprovals.serializer(), message)

    is ClientMessage.SetPacketGroup ->
        envelope(ClientMessageType.SET_PACKET_GROUP, ClientMessage.SetPacketGroup.serializer(), message)

    else -> wrongGroup(message)
}

private fun encodeAgent(message: HostMessage): ByteArray = when (message) {
    is HostMessage.TaskPosted ->
        envelope(HostMessageType.TASK_POSTED, HostMessage.TaskPosted.serializer(), message)

    is HostMessage.AgentSnapshot ->
        envelope(HostMessageType.AGENT_SNAPSHOT, HostMessage.AgentSnapshot.serializer(), message)

    is HostMessage.RunControlled ->
        envelope(HostMessageType.RUN_CONTROLLED, HostMessage.RunControlled.serializer(), message)

    is HostMessage.PlanDecided ->
        envelope(HostMessageType.PLAN_DECIDED, HostMessage.PlanDecided.serializer(), message)

    is HostMessage.ApprovalAnswered ->
        envelope(HostMessageType.APPROVAL_ANSWERED, HostMessage.ApprovalAnswered.serializer(), message)

    is HostMessage.PendingApprovalsSnapshot ->
        envelope(
            HostMessageType.PENDING_APPROVALS_SNAPSHOT,
            HostMessage.PendingApprovalsSnapshot.serializer(),
            message,
        )

    is HostMessage.PacketGroupSet ->
        envelope(HostMessageType.PACKET_GROUP_SET, HostMessage.PacketGroupSet.serializer(), message)

    else -> wrongGroup(message)
}

private fun decodeAgentClient(env: WireEnvelope): DecodeResult<ClientMessage>? = when (env.type) {
    ClientMessageType.POST_TASK -> decode(env, ClientMessage.PostTask.serializer())
    ClientMessageType.AGENT_STATUS -> decode(env, ClientMessage.AgentStatus.serializer())
    ClientMessageType.RUN_CONTROL -> decode(env, ClientMessage.RunControl.serializer())
    ClientMessageType.PLAN_DECISION -> decode(env, ClientMessage.PlanDecision.serializer())
    ClientMessageType.APPROVAL_ANSWER -> decode(env, ClientMessage.ApprovalAnswer.serializer())
    ClientMessageType.PENDING_APPROVALS -> decode(env, ClientMessage.PendingApprovals.serializer())
    ClientMessageType.SET_PACKET_GROUP -> decode(env, ClientMessage.SetPacketGroup.serializer())
    else -> null
}

private fun decodeAgentHost(env: WireEnvelope): DecodeResult<HostMessage>? = when (env.type) {
    HostMessageType.TASK_POSTED -> decode(env, HostMessage.TaskPosted.serializer())
    HostMessageType.AGENT_SNAPSHOT -> decode(env, HostMessage.AgentSnapshot.serializer())
    HostMessageType.RUN_CONTROLLED -> decode(env, HostMessage.RunControlled.serializer())
    HostMessageType.PLAN_DECIDED -> decode(env, HostMessage.PlanDecided.serializer())
    HostMessageType.APPROVAL_ANSWERED -> decode(env, HostMessage.ApprovalAnswered.serializer())
    HostMessageType.PENDING_APPROVALS_SNAPSHOT -> decode(env, HostMessage.PendingApprovalsSnapshot.serializer())
    HostMessageType.PACKET_GROUP_SET -> decode(env, HostMessage.PacketGroupSet.serializer())
    else -> null
}

// ——— Модели: конфигурация, сохранение, проверка доступа ———

private fun encodeModelConfig(message: ClientMessage): ByteArray = when (message) {
    is ClientMessage.AgentConfigRequest -> envelope(
        ClientMessageType.AGENT_CONFIG_REQUEST,
        ClientMessage.AgentConfigRequest.serializer(),
        message,
    )

    is ClientMessage.SaveAgentConfig ->
        envelope(ClientMessageType.SAVE_AGENT_CONFIG, ClientMessage.SaveAgentConfig.serializer(), message)

    is ClientMessage.CheckModel ->
        envelope(ClientMessageType.CHECK_MODEL, ClientMessage.CheckModel.serializer(), message)

    else -> wrongGroup(message)
}

private fun encodeModelConfig(message: HostMessage): ByteArray = when (message) {
    is HostMessage.AgentConfigSnapshot -> envelope(
        HostMessageType.AGENT_CONFIG_SNAPSHOT,
        HostMessage.AgentConfigSnapshot.serializer(),
        message,
    )

    is HostMessage.AgentConfigSaved ->
        envelope(HostMessageType.AGENT_CONFIG_SAVED, HostMessage.AgentConfigSaved.serializer(), message)

    is HostMessage.ModelCheckResult ->
        envelope(HostMessageType.MODEL_CHECK_RESULT, HostMessage.ModelCheckResult.serializer(), message)

    else -> wrongGroup(message)
}

private fun decodeModelConfigClient(env: WireEnvelope): DecodeResult<ClientMessage>? = when (env.type) {
    ClientMessageType.AGENT_CONFIG_REQUEST -> decode(env, ClientMessage.AgentConfigRequest.serializer())
    ClientMessageType.SAVE_AGENT_CONFIG -> decode(env, ClientMessage.SaveAgentConfig.serializer())
    ClientMessageType.CHECK_MODEL -> decode(env, ClientMessage.CheckModel.serializer())
    else -> null
}

private fun decodeModelConfigHost(env: WireEnvelope): DecodeResult<HostMessage>? = when (env.type) {
    HostMessageType.AGENT_CONFIG_SNAPSHOT -> decode(env, HostMessage.AgentConfigSnapshot.serializer())
    HostMessageType.AGENT_CONFIG_SAVED -> decode(env, HostMessage.AgentConfigSaved.serializer())
    HostMessageType.MODEL_CHECK_RESULT -> decode(env, HostMessage.ModelCheckResult.serializer())
    else -> null
}

// ——— Ключи провайдеров: запись, удаление, состояние (T-1.58) ———
//
// Отдельная группа, а не строки в группе моделей: у ключей свой повод меняться — они
// единственные данные, которые уходят к хосту и никогда не возвращаются обратно.

private fun encodeModelSecrets(message: ClientMessage): ByteArray = when (message) {
    is ClientMessage.SetModelSecret ->
        envelope(ClientMessageType.SET_MODEL_SECRET, ClientMessage.SetModelSecret.serializer(), message)

    is ClientMessage.DeleteModelSecret ->
        envelope(ClientMessageType.DELETE_MODEL_SECRET, ClientMessage.DeleteModelSecret.serializer(), message)

    is ClientMessage.ModelSecrets ->
        envelope(ClientMessageType.MODEL_SECRETS, ClientMessage.ModelSecrets.serializer(), message)

    else -> wrongGroup(message)
}

private fun encodeModelSecrets(message: HostMessage): ByteArray = when (message) {
    is HostMessage.ModelSecretChanged ->
        envelope(HostMessageType.MODEL_SECRET_CHANGED, HostMessage.ModelSecretChanged.serializer(), message)

    is HostMessage.ModelSecretsSnapshot ->
        envelope(HostMessageType.MODEL_SECRETS_SNAPSHOT, HostMessage.ModelSecretsSnapshot.serializer(), message)

    else -> wrongGroup(message)
}

private fun decodeModelSecretsClient(env: WireEnvelope): DecodeResult<ClientMessage>? = when (env.type) {
    ClientMessageType.SET_MODEL_SECRET -> decode(env, ClientMessage.SetModelSecret.serializer())
    ClientMessageType.DELETE_MODEL_SECRET -> decode(env, ClientMessage.DeleteModelSecret.serializer())
    ClientMessageType.MODEL_SECRETS -> decode(env, ClientMessage.ModelSecrets.serializer())
    else -> null
}

private fun decodeModelSecretsHost(env: WireEnvelope): DecodeResult<HostMessage>? = when (env.type) {
    HostMessageType.MODEL_SECRET_CHANGED -> decode(env, HostMessage.ModelSecretChanged.serializer())
    HostMessageType.MODEL_SECRETS_SNAPSHOT -> decode(env, HostMessage.ModelSecretsSnapshot.serializer())
    else -> null
}

// ——— Журнал вызовов инструментов: страницы и полное содержимое (T-1.3) ———
//
// Отдельная группа, а не строки в группе агента: у журнала свой повод меняться —
// он единственные данные, которые листаются страницами и по которым нужен отдельный
// запрос полного содержимого, когда страница несёт только превью.

private fun encodeToolLog(message: ClientMessage): ByteArray = when (message) {
    is ClientMessage.ToolCalls ->
        envelope(ClientMessageType.TOOL_CALLS, ClientMessage.ToolCalls.serializer(), message)

    is ClientMessage.ToolCallDetail ->
        envelope(ClientMessageType.TOOL_CALL_DETAIL, ClientMessage.ToolCallDetail.serializer(), message)

    else -> wrongGroup(message)
}

private fun encodeToolLog(message: HostMessage): ByteArray = when (message) {
    is HostMessage.ToolCallPage ->
        envelope(HostMessageType.TOOL_CALL_PAGE, HostMessage.ToolCallPage.serializer(), message)

    is HostMessage.ToolCallContent ->
        envelope(HostMessageType.TOOL_CALL_CONTENT, HostMessage.ToolCallContent.serializer(), message)

    else -> wrongGroup(message)
}

private fun decodeToolLogClient(env: WireEnvelope): DecodeResult<ClientMessage>? = when (env.type) {
    ClientMessageType.TOOL_CALLS -> decode(env, ClientMessage.ToolCalls.serializer())
    ClientMessageType.TOOL_CALL_DETAIL -> decode(env, ClientMessage.ToolCallDetail.serializer())
    else -> null
}

private fun decodeToolLogHost(env: WireEnvelope): DecodeResult<HostMessage>? = when (env.type) {
    HostMessageType.TOOL_CALL_PAGE -> decode(env, HostMessage.ToolCallPage.serializer())
    HostMessageType.TOOL_CALL_CONTENT -> decode(env, HostMessage.ToolCallContent.serializer())
    else -> null
}
