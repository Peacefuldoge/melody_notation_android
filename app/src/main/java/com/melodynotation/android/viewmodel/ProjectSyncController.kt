package com.melodynotation.android.viewmodel

import com.melodynotation.android.bridge.SyncBackup
import com.melodynotation.android.bridge.SyncReport
import com.melodynotation.android.sync.ProjectSyncService
import com.melodynotation.android.sync.SyncCatalog
import com.melodynotation.android.sync.SyncResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File

data class ProjectSyncUi(
    val visible: Boolean = false,
    val busy: Boolean = false,
    val report: SyncReport = SyncReport(),
    val catalog: SyncCatalog? = null,
    val backups: List<SyncBackup>? = null,
    val problem: String = "",
)

/** Serialize sync operations. Slow provider transfers never hold the editor mutation lock. */
internal class ProjectSyncController(
    private val state: MutableStateFlow<WorkspaceUiState>,
    private val scope: CoroutineScope,
    private val service: ProjectSyncService,
    private val mutations: Mutex,
    private val projectsRoot: File,
    private val recording: () -> Boolean,
    private val afterApply: suspend (String) -> Unit,
    private val afterCopy: suspend () -> Unit,
    private val notify: (String) -> Unit,
) {
    private val operations = Mutex()
    private val queuedChecks = mutableSetOf<String>()
    private val active get() = state.value.activeProject?.path

    private fun update(root: String, transform: (ProjectSyncUi) -> ProjectSyncUi) {
        state.update { if (it.activeProject?.path == root) it.copy(sync = transform(it.sync)) else it }
    }

    private fun run(root: String, background: Boolean = false, work: suspend () -> Unit) {
        scope.launch {
            operations.withLock {
                if (background) queuedChecks.remove(root)
                if (!background && (active != root || !state.value.sync.visible)) return@withLock
                update(root) { it.copy(busy = true, problem = "") }
                try {
                    work()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    val reason = if (error is SecurityException) "共享目录权限已失效，请重新授权"
                        else error.message?.take(360) ?: "同步失败，请稍后重试"
                    update(root) { it.copy(problem = reason) }
                    if (root == active && !state.value.sync.visible) notify(reason)
                } finally {
                    update(root) { it.copy(busy = false) }
                }
            }
        }
    }

    private fun show(root: String, result: SyncResult) {
        if (active != root) return
        val old = state.value.sync
        update(root) { it.copy(report = result.report, catalog = null, backups = null, problem = result.problem) }
        if (!old.visible) {
            if (result.problem.isNotEmpty()) notify(result.problem)
            else if (result.report.reviewable && result.report.token != old.report.token) {
                notify("共享目录有待确认的版本，请从项目菜单打开“共享目录同步”")
            }
        }
    }

    fun open() {
        val root = active ?: return
        update(root) { it.copy(visible = true) }
        if (!state.value.sync.busy && !state.value.sync.report.reviewable) refresh()
    }

    fun dismiss() {
        val root = active ?: return
        update(root) { it.copy(visible = false, catalog = null, backups = null) }
    }

    fun back() {
        val root = active ?: return
        update(root) { it.copy(catalog = null, backups = null) }
    }

    fun foreground() {
        val ui = state.value
        // A picker or confirmation dialog can cause ON_RESUME. Preserve the token on screen.
        if (!ui.isInitializing && !ui.sync.visible && !ui.changingWorkspace) active?.let(::saved)
    }

    fun saved(root: String) {
        if (!queuedChecks.add(root)) return
        run(root, background = true) { show(root, service.refresh(root)) }
    }

    fun refresh() {
        val root = active ?: return
        run(root) { show(root, service.refresh(root)) }
    }

    fun selectedTree(root: String, tree: String) {
        run(root) {
            val current = service.status(root)
            if (current.enabled) {
                show(root, service.reauthorize(root, tree))
            } else {
                val catalog = service.catalog(root, tree)
                update(root) { if (it.visible) it.copy(catalog = catalog, report = current) else it }
            }
        }
    }

    fun bind(project: String) {
        val root = active ?: return
        val choice = state.value.sync.catalog ?: return
        run(root) {
            check(state.value.sync.catalog == choice)
            check(project.isEmpty() || choice.projects.any { it.projectId == project } ||
                project == state.value.sync.report.projectId)
            show(root, service.bind(root, choice.tree, project))
        }
    }

    fun disable() {
        val root = active ?: return
        run(root) { show(root, SyncResult(service.disable(root))) }
    }

    fun listBackups() {
        val root = active ?: return
        run(root) {
            val result = service.command(root, "backups", buildJsonObject {})
            update(root) { if (it.visible) it.copy(backups = result.backups) else it }
        }
    }

    fun previewBackup(revision: String) {
        val root = active ?: return
        run(root) {
            val result = service.command(root, "preview_backup", buildJsonObject { put("revision_id", revision) })
            show(root, SyncResult(result))
        }
    }

    fun copyIncoming(token: String) {
        val project = state.value.activeProject ?: return
        val root = project.path
        run(root) {
            val report = state.value.sync.report
            check(report.reviewable && report.token == token && report.status != "restore") { "请重新检查传入版本" }
            val destination = withContext(Dispatchers.IO) {
                newProjectDestination(projectsRoot, "${project.name} - 对端副本")
            }
            service.command(root, "copy", buildJsonObject {
                put("token", token)
                put("destination", destination.absolutePath)
            })
            afterCopy()
            notify("已另存为 ${destination.name}，原工程保持不变")
        }
    }

    fun apply(token: String, resolution: String) {
        val root = active ?: return
        run(root) {
            val applied = mutations.withLock {
                val ui = state.value
                val report = ui.sync.report
                val allowed = when (report.status) {
                    "merge", "incoming" -> resolution == "merge"
                    "conflict" -> resolution == "incoming" || resolution == "local"
                    "restore" -> resolution == "restore"
                    else -> false
                }
                check(ui.sync.visible && report.reviewable && report.token == token && allowed) {
                    "当前预览已变化，请重新检查"
                }
                val guard = ui.syncGuard(root, recording())
                check(guard.allowed) { "请先保存全部标签、处理源码草稿，并结束录制和识谱" }
                state.update { it.copy(changingWorkspace = true) }
                try {
                    val result = service.command(root, "apply", buildJsonObject {
                        put("token", token)
                        put("resolution", resolution)
                        put("confirmed", true)
                        putJsonArray("dirty") {}
                        put("recording", guard.recording)
                    })
                    check(result.status == "applied") { result.message.ifBlank { "未应用变更，请重新检查" } }
                    show(root, SyncResult(result))
                    afterApply(root)
                    result
                } finally {
                    state.update { it.copy(changingWorkspace = false) }
                }
            }
            notify("已备份并应用，可从“恢复备份”找回之前的工程")
            if (applied.enabled) show(root, service.refresh(root))
        }
    }
}
