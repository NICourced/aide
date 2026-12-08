package dev.aide.client.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.aide.client.state.AppStateStore
import dev.aide.client.state.HostClient
import dev.aide.client.state.HostSession
import dev.aide.client.state.ScreenState
import dev.aide.client.state.settings.SettingsStore
import dev.aide.client.ui.AgentDestination
import dev.aide.client.ui.CallLogDestination
import dev.aide.client.ui.Destination
import dev.aide.client.ui.SettingsDestination
import dev.aide.client.ui.loadFile
import dev.aide.client.ui.openRepository
import dev.aide.domain.ChangePacket
import dev.aide.domain.PacketId
import dev.aide.protocol.FileContentPayload
import dev.aide.protocol.FileTreePayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Ветки инбокса и diff пакета (T-1.28).
 *
 * Вынесены из App, чтобы не раздувать её cyclomatic complexity и длину;
 * публичный интерфейс App не меняется.
 */
@Composable
internal fun InboxDestination(
    session: HostSession,
    onOpenPacket: (PacketId) -> Unit,
) {
    InboxScreen(
        packets = session.packets,
        onOpenPacket = onOpenPacket,
    )
}

/** Просмотр diff пакета; если пакет не найден — возврат в инбокс. */
@Composable
internal fun PacketDiffDestination(
    packetId: PacketId,
    packets: List<ChangePacket>,
    onBack: () -> Unit,
    onMissing: () -> Unit,
) {
    val packet = packets.find { it.id == packetId }
    if (packet == null) {
        // Навигация — side-effect; нельзя звать onMissing прямо в теле composable,
        // иначе при рекомпозиции произойдёт изменение состояния во время композиции
        // и возможен бесконечный цикл.
        LaunchedEffect(packetId) { onMissing() }
    } else {
        PacketDiffScreen(packet = packet, onBack = onBack)
    }
}

/** Состояние, необходимое веткам основной навигации. */
internal data class AppDestinationState(
    val session: HostSession,
    val client: HostClient,
    val settings: SettingsStore,
    val store: AppStateStore,
    val tree: ScreenState<FileTreePayload>,
    val file: ScreenState<FileContentPayload>,
    val scope: CoroutineScope,
)

/** Ветки основной навигации по destination. */
@Composable
internal fun Destinations(
    destination: Destination,
    navigateTo: (Destination) -> Unit,
    state: AppDestinationState,
) {
    when (val current = destination) {
        Destination.Agent -> AgentDestination(
            session = state.session,
            client = state.client,
            settings = state.settings,
            state = state.store,
            onOpenLog = { navigateTo(Destination.CallLog) },
        )

        Destination.CallLog -> CallLogDestination(
            state = state.store,
            client = state.client,
            session = state.session,
            scope = state.scope,
            onBack = { navigateTo(Destination.Agent) },
        )

        Destination.Settings -> SettingsDestination(
            settings = state.settings,
            session = state.session,
            client = state.client,
            scope = state.scope,
            onOpenRepository = { path ->
                if (path.isNotBlank()) navigateTo(Destination.Repository)
                state.scope.launch { openRepository(state.client, state.store, path) }
            },
        )

        Destination.Repository -> RepoScreen(
            treeState = state.tree,
            fileState = state.file,
            onFileClick = { path ->
                state.store.selectFile(path)
                state.scope.launch { loadFile(state.client, state.store, path) }
            },
            onRetry = {
                state.scope.launch {
                    openRepository(state.client, state.store, state.settings.repositoryPath.orEmpty())
                }
            },
            onBack = {
                state.store.selectFile(null)
                state.client.closeFile()
            },
        )

        Destination.Inbox -> InboxDestination(
            session = state.session,
            onOpenPacket = { packetId -> navigateTo(Destination.PacketDiff(packetId)) },
        )

        is Destination.PacketDiff -> PacketDiffDestination(
            packetId = current.packetId,
            packets = state.session.packets,
            onBack = { navigateTo(Destination.Inbox) },
            onMissing = { navigateTo(Destination.Inbox) },
        )
    }
}
