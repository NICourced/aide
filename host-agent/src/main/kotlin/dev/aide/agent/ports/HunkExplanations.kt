package dev.aide.agent.ports

import dev.aide.domain.AgentRun
import dev.aide.domain.FileChange
import dev.aide.domain.HunkExplanation
import dev.aide.domain.HunkId
import dev.aide.domain.Task
import kotlinx.coroutines.CancellationException

/**
 * Порт объяснений hunk'ов пакета изменений (T-1.25).
 *
 * Реализация живёт в `host-core` и вызывает модель: рантайм агента остаётся
 * независимым от провайдеров и сети, но знает, что объяснения можно попросить.
 */
fun interface HunkExplanations {

    /**
     * Объясняет hunk'и файлов пакета; вызывается один раз при сборке ревизии.
     *
     * Возвращает только то, что удалось объяснить: отсутствие ключа — нормальный
     * исход (модель не настроена, отказала, вернула неразборчивый ответ), а не сбой.
     * Бросает только [CancellationException].
     */
    suspend fun explain(task: Task, run: AgentRun, files: List<FileChange>): Map<HunkId, HunkExplanation>
}
