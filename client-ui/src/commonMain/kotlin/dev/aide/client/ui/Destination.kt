package dev.aide.client.ui

import dev.aide.domain.PacketId

/** Куда приложение может перейти. Один экран — одна задача (FR-LAYOUT-5). */
internal sealed class Destination {
    data object Repository : Destination()
    data object Agent : Destination()
    data object CallLog : Destination()
    data object Settings : Destination()
    data object Inbox : Destination()
    data class PacketDiff(val packetId: PacketId) : Destination()
}
