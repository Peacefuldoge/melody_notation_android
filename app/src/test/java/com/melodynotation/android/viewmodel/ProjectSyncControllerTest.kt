package com.melodynotation.android.viewmodel

import com.melodynotation.android.bridge.ProjectInfo
import com.melodynotation.android.bridge.SyncReport
import com.melodynotation.android.sync.ProjectSyncService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectSyncControllerTest {
    @get:Rule val temp = TemporaryFolder()
    private val root = "/projects/current"
    private val report = SyncReport(enabled = true, status = "conflict", token = "preview-a")
    private val state = MutableStateFlow(WorkspaceUiState(
        isInitializing = false, activeProject = ProjectInfo("work", root),
        sync = ProjectSyncUi(visible = true, report = report),
    ))
    private val lock = Mutex()
    private val calls = mutableListOf<Pair<String, JsonObject>>()
    private var reloads = 0

    private fun controller(scope: CoroutineScope): ProjectSyncController {
        val service = ProjectSyncService(
            temp.newFolder(), temp.newFolder(), open = { error("Unexpected provider") }, persist = {},
        ) { _, action, options ->
            calls += action to options
            if (action == "apply") SyncReport(status = "applied") else SyncReport()
        }
        return ProjectSyncController(
            state, scope, service, lock, temp.newFolder(),
            recording = { false }, afterApply = { reloads++ }, afterCopy = {}, notify = {},
        )
    }

    private suspend fun CoroutineScope.awaitWorkers() {
        coroutineContext[Job]!!.children.toList().forEach { it.join() }
    }

    @Test fun savingOrRecordingWhileWaitingForLockPreventsStaleApply() = runBlocking {
        val controller = controller(this)
        lock.lock()
        controller.apply("preview-a", "incoming")
        yield()
        val draft = OpenDocumentTab("/projects/current/new.drum", "new.drum", "new.drum", "drum", dirty = true)
        state.value = state.value.copy(openTabs = listOf(draft))
        lock.unlock()
        awaitWorkers()
        assertTrue(calls.none { it.first == "apply" })
        assertEquals(0, reloads)
        assertTrue(state.value.openTabs.single().dirty)
        assertFalse(state.value.changingWorkspace)
    }

    @Test fun foregroundAndBadTokenNeverApplyOrRefreshDuringReview() = runBlocking {
        val controller = controller(this)
        controller.foreground()
        controller.apply("old", "incoming")
        controller.apply("preview-a", "merge")
        awaitWorkers()
        assertTrue(calls.none { it.first == "apply" || it.first == "refresh" })
        assertEquals(0, reloads)
    }

    @Test fun explicitResolutionCarriesCheckedTokenAndReloadsExactlyOnce() = runBlocking {
        val controller = controller(this)
        controller.apply("preview-a", "local")
        awaitWorkers()
        val options = calls.single { it.first == "apply" }.second
        assertEquals("true", options.getValue("confirmed").jsonPrimitive.content)
        assertEquals("preview-a", options.getValue("token").jsonPrimitive.content)
        assertEquals("local", options.getValue("resolution").jsonPrimitive.content)
        assertEquals("false", options.getValue("recording").jsonPrimitive.content)
        assertEquals("[]", options.getValue("dirty").toString())
        assertEquals(1, reloads)
        assertFalse(state.value.changingWorkspace)
    }
}
