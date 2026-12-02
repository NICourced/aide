package dev.aide.host.store

import dev.aide.domain.TaskId
import dev.aide.host.store.db.HostDatabase
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/**
 * Хранилище ручных переопределений семантической группы пакета по задаче (T-1.27).
 *
 * Ключ — задача, а не ревизия: новая ревизия пакета наследует переопределение,
 * иначе «сохраняется» было бы ложью. Переопределение сильнее метки, предложенной
 * агентом; снятие переопределения возвращает пакет к эффективной группе по правилам
 * домена.
 */
class PacketGroupOverrideStore internal constructor(private val database: HostDatabase) {

    /**
     * Сохраняет или заменяет переопределение группы для задачи.
     *
     * Метка считается уже нормализованной: проверку [dev.aide.domain.normalizeGroupLabel]
     * выполняет вызывающий код, потому что попытка сохранить мусор — это ошибка
     * запроса, а не хранилища.
     */
    fun upsert(taskId: TaskId, group: String, updatedAt: Instant = Clock.System.now()) {
        database.packetGroupOverrideQueries.insertOrReplace(
            task_id = taskId.value,
            group_label = group,
            updated_at = updatedAt.toEpochMilliseconds(),
        )
    }

    /** Читает переопределение группы для задачи; null, если не задано. */
    fun byTask(taskId: TaskId): String? =
        database.packetGroupOverrideQueries.byTask(taskId.value).executeAsOneOrNull()?.group_label

    /** Все переопределения в виде карты taskId → groupLabel. */
    fun all(): Map<String, String> =
        database.packetGroupOverrideQueries.all().executeAsList().associate { it.task_id to it.group_label }

    /** Удаляет переопределение для задачи. */
    fun delete(taskId: TaskId) {
        database.packetGroupOverrideQueries.delete(taskId.value)
    }
}
