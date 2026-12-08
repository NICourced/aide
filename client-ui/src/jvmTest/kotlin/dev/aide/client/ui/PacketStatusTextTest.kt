package dev.aide.client.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import dev.aide.client.ui.strings.Strings
import dev.aide.client.ui.strings.packetStatusResource
import dev.aide.domain.PacketStatus
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-1.28: статус пакета показывается названием из ресурсов, а не именем
 * перечисления.
 */
@OptIn(ExperimentalTestApi::class)
class PacketStatusTextTest {

    @Test
    fun `каждый статус показывается названием из ресурсов`() = runComposeUiTest {
        setContent {
            Column {
                PacketStatus.entries.forEach { status ->
                    Text(Strings.text(packetStatusResource(status)))
                }
            }
        }

        onNodeWithText("ожидает ревью").assertIsDisplayed()
        onNodeWithText("в работе").assertIsDisplayed()
        onNodeWithText("принят").assertIsDisplayed()
        onNodeWithText("отклонён").assertIsDisplayed()
        PacketStatus.entries.forEach { status ->
            onNodeWithText(status.name).assertDoesNotExist()
        }
    }

    @Test
    fun `разные статусы дают разные строки`() {
        val resources = PacketStatus.entries.map { packetStatusResource(it) }

        assertEquals(PacketStatus.entries.size, resources.toSet().size)
    }
}
