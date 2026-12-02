package dev.aide.agent.ports

import dev.aide.domain.AgentRun
import dev.aide.domain.FileChange
import dev.aide.domain.HunkExplanation
import dev.aide.domain.HunkId
import dev.aide.domain.Task
import kotlinx.coroutines.CancellationException

/**
 * Порт объяснений пакета изменений (T-1.25, T-1.27).
 *
 * Реализация живёт в `host-core` и вызывает модель: рантайм агента остаётся
 * независимым от провайдеров и сети, но знает, что объяснения можно попросить.
 * Один вызов возвращает и объяснения hunk'ов, и предложенную семантическую группу пакета.
 */
fun interface PacketExplanations {

    /**
     * Объясняет hunk'и файлов пакета и предлагает его семантическую группу;
     * вызывается один раз при сборке ревизии.
     *
     * Возвращает только то, что удалось объяснить: отсутствие ключа — нормальный
     * исход (модель не настроена, отказала, вернула неразборчивый ответ), а не сбой.
     * Бросает только [CancellationException].
     */
    suspend fun explain(task: Task, run: AgentRun, files: List<FileChange>): PacketExplanation
}

/**
 * Результат объяснения пакета: объяснения по hunk'ам и предложенная группа.
 *
 * @param hunks Объяснения по идентификатору hunk'а; отсутствие ключа означает,
 *   что модель не смогла объяснить конкретный блок.
 * @param semanticGroup Нормализованная семантическая группа пакета; null, если
 *   модель не выдала уверенной метки.
 */
data class PacketExplanation(
    val hunks: Map<HunkId, HunkExplanation>,
    val semanticGroup: String? = null,
)
