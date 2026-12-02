package dev.aide.host.store

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.aide.domain.TaskId
import dev.aide.host.store.db.HostDatabase
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Ручные переопределения семантической группы пакета по задаче (T-1.27). */
class PacketGroupOverrideStoreTest {

    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { HostDatabase.Schema.create(it) }
    private val store = HostStore(HostDatabase(driver))

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun `сохранённое переопределение читается по задаче`() {
        store.packetGroupOverrides.upsert(TaskId("t-1"), "Авторизация")

        assertEquals("Авторизация", store.packetGroupOverrides.byTask(TaskId("t-1")))
    }

    @Test
    fun `upsert заменяет прежнее значение`() {
        store.packetGroupOverrides.upsert(TaskId("t-1"), "Авторизация")
        store.packetGroupOverrides.upsert(TaskId("t-1"), "Сеть")

        assertEquals("Сеть", store.packetGroupOverrides.byTask(TaskId("t-1")))
        assertEquals(mapOf("t-1" to "Сеть"), store.packetGroupOverrides.all())
    }

    @Test
    fun `delete снимает переопределение`() {
        store.packetGroupOverrides.upsert(TaskId("t-1"), "Авторизация")

        store.packetGroupOverrides.delete(TaskId("t-1"))

        assertNull(store.packetGroupOverrides.byTask(TaskId("t-1")))
        assertEquals(emptyMap(), store.packetGroupOverrides.all())
    }

    @Test
    fun `переопределение переживает закрытие и повторное открытие файловой базы`() {
        val directory = Files.createTempDirectory("aide-group-override-restart-")
        val path = directory.resolve("host.db")
        try {
            DatabaseFactory.open(path).use { it.packetGroupOverrides.upsert(TaskId("t-restart"), "Рефакторинг") }

            DatabaseFactory.open(path).use { reopened ->
                assertEquals("Рефакторинг", reopened.packetGroupOverrides.byTask(TaskId("t-restart")))
                assertEquals(mapOf("t-restart" to "Рефакторинг"), reopened.packetGroupOverrides.all())
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
