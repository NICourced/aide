package dev.aide.host.packet

import dev.aide.agent.ports.ChangePackets
import dev.aide.agent.ports.PacketAssemblyException
import dev.aide.agent.ports.PacketExplanations
import dev.aide.domain.AgentRun
import dev.aide.domain.ChangePacket
import dev.aide.domain.ChangeProposal
import dev.aide.domain.ChangeSource
import dev.aide.domain.FileChange
import dev.aide.domain.Hunk
import dev.aide.domain.HunkExplanation
import dev.aide.domain.HunkId
import dev.aide.domain.HunkRisk
import dev.aide.domain.PacketId
import dev.aide.domain.PacketStatus
import dev.aide.domain.RiskLevel
import dev.aide.domain.Task
import dev.aide.domain.TestState
import dev.aide.domain.TestStatus
import dev.aide.domain.relation.importRelations
import dev.aide.domain.risk.riskAreasOf
import dev.aide.host.diff.LineDiffEngine
import dev.aide.host.risk.DeterministicChangeRisk
import dev.aide.host.server.ClientSessions
import dev.aide.host.store.HostStore
import dev.aide.host.workspace.OpenWorkspaces
import dev.aide.protocol.HostEvent
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.Instant

/**
 * Сборка и сохранение неизменяемого пакета изменений после прогона (T-1.24, T-1.26, T-1.27).
 *
 * Пакет собирается из git-diff между базовой и задачной ветками и из очереди
 * неприменённых предложений по задаче. Доработка создаёт новую ревизию;
 * прежняя остаётся неизменной в базе.
 * Каждый hunk обогащается рисками (путь + мнение модели) и связанными файлами
 * по графу импортов. Семантическая группа пакета берётся из explainer'а
 * и сохраняется в поле [ChangePacket.semanticGroup].
 */
class ChangePacketAssembler(
    private val workspaces: OpenWorkspaces,
    private val store: HostStore,
    private val sessions: ClientSessions,
    private val clock: () -> Instant,
    private val explainer: PacketExplanations,
    private val diffEngine: LineDiffEngine = LineDiffEngine(),
) : ChangePackets {

    @Suppress("TooGenericExceptionCaught")
    // точка входа: любая непредвиденная ошибка сборки оборачивается в PacketAssemblyException
    override suspend fun publish(task: Task, run: AgentRun): ChangePacket = try {
        assemble(task, run)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: PacketAssemblyException) {
        throw error
    } catch (error: Exception) {
        throw PacketAssemblyException("сборка пакета не удалась: ${error.message}", error)
    }

    private suspend fun assemble(task: Task, run: AgentRun): ChangePacket {
        val opened = workspaces.current() ?: throw PacketAssemblyException("нет открытого воркспейса")
        val baseBranch = task.baseBranch ?: throw PacketAssemblyException("базовая ветка задачи не записана")

        val changeSet = opened.git.changeSets.read(baseBranch, task.branch)
        val diffFiles = changeSet.files.map { diffEngine.diff(it) }
        val proposals = store.proposals.byTask(task.id)
        val merged = mergeFiles(diffFiles, proposals)
        val explanation = explainer.explain(task, run, merged)
        val trackedSources = opened.git.changeSets.trackedSources(changeSet.headCommit)
        val relations = importRelations(merged.map { it.path }, trackedSources)
        val explainedFiles = enrichExplanations(merged, explanation.hunks, relations)

        val risk = packetRisk(run, explainedFiles, proposals)
        val tests = packetTests(run)
        val packet = ChangePacket(
            id = PacketId(task.id.value),
            revision = 0,
            taskId = task.id,
            title = task.title,
            summary = run.plan.joinToString("; ") { it.summary },
            files = explainedFiles,
            risk = risk,
            tests = tests,
            source = ChangeSource.AGENT,
            status = PacketStatus.AWAITING_REVIEW,
            branch = task.branch,
            baseCommit = changeSet.baseCommit,
            headCommit = changeSet.headCommit,
            semanticGroup = explanation.semanticGroup,
            snapshotRef = run.snapshots.firstOrNull(),
            createdAt = clock(),
        )
        val saved = store.packets.saveNewRevision(packet)
        sessions.broadcast(HostEvent.ChangePacketRecorded(saved))
        return saved
    }

    private fun mergeFiles(diffFiles: List<FileChange>, proposals: List<ChangeProposal>): List<FileChange> {
        val byPath = linkedMapOf<String, MutableList<FileChange>>()
        diffFiles.forEach { byPath.getOrPut(it.path) { mutableListOf() } += it }
        proposals.flatMap { it.files }.forEach { byPath.getOrPut(it.path) { mutableListOf() } += it }
        return byPath.map { (_, list) -> if (list.size == 1) list.single() else mergeFileChanges(list) }
    }

    private fun mergeFileChanges(changes: List<FileChange>): FileChange {
        val path = changes.last().path
        val hunks = changes.flatMap { it.hunks }
            .mapIndexed { index, hunk -> hunk.withId(HunkId("${hunk.id.value}#${index + 1}")) }
        return FileChange(
            path = path,
            changeKind = changes.last().changeKind,
            hunks = hunks,
            contextGaps = emptyList(),
            addedLines = changes.sumOf { it.addedLines },
            removedLines = changes.sumOf { it.removedLines },
            previousPath = changes.firstNotNullOfOrNull { it.previousPath },
        )
    }

    private fun Hunk.withId(id: HunkId): Hunk = copy(id = id)

    private fun enrichExplanations(
        files: List<FileChange>,
        explanations: Map<HunkId, HunkExplanation>,
        relations: Map<String, List<String>>,
    ): List<FileChange> = files.map { file ->
        file.copy(hunks = file.hunks.map { hunk -> enrichHunk(hunk, explanations[hunk.id], relations[hunk.filePath]) })
    }

    private fun enrichHunk(
        hunk: Hunk,
        modelExplanation: HunkExplanation?,
        relatedFiles: List<String>?,
    ): Hunk {
        val pathRisks = riskAreasOf(hunk.filePath)
        val behaviorRisks = modelExplanation?.risks?.filter { it == HunkRisk.DEFAULT_BEHAVIOR } ?: emptyList()
        val combinedRisks = HunkRisk.entries.filter { it in pathRisks || it in behaviorRisks }
        val files = relatedFiles ?: emptyList()
        val explanation = when {
            modelExplanation != null -> modelExplanation.copy(risks = combinedRisks, relatedFiles = files)
            combinedRisks.isNotEmpty() || files.isNotEmpty() ->
                HunkExplanation(what = "", why = "", risks = combinedRisks, relatedFiles = files)
            else -> null
        }
        return hunk.copy(explanation = explanation)
    }

    private suspend fun packetRisk(run: AgentRun, files: List<FileChange>, proposals: List<ChangeProposal>): RiskLevel {
        if (files.isEmpty() && proposals.isEmpty()) return RiskLevel.NORMAL
        val proposalRisks = proposals.map { it.risk }
        val diffRisk = DeterministicChangeRisk(store.runs).assess(run.id, "change_packet", files)
        return (proposalRisks + diffRisk).maxByOrNull { it.ordinal } ?: RiskLevel.NORMAL
    }

    private fun packetTests(run: AgentRun): TestStatus {
        val report = run.testReport
        return if (report == null) {
            TestStatus(state = TestState.NOT_RUN)
        } else {
            TestStatus(
                state = report.state ?: TestState.NOT_RUN,
                failed = report.failures.map { it.name },
                lintFindings = report.lintFindings?.size ?: 0,
            )
        }
    }
}
