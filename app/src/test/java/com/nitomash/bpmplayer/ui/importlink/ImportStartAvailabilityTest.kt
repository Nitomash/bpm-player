package com.nitomash.bpmplayer.ui.importlink

import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRoot
import com.nitomash.bpmplayer.domain.linkimport.ImportJobState
import com.nitomash.bpmplayer.domain.linkimport.ImportPreview
import com.nitomash.bpmplayer.domain.linkimport.ImportSourceKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportStartAvailabilityTest {

    private val root = AppLibraryRoot("content://root", "Music")

    @Test
    fun `cancel stays visible from registration through download in every mode`() {
        val active = listOf(
            ImportJobState.Queued,
            ImportJobState.Planning(null),
            ImportJobState.Downloading("track", 0, 1, 0, null),
            ImportJobState.Indexing("destination"),
            ImportJobState.Cancelling,
        )
        for (mode in ImportFormMode.entries) {
            assertTrue(ImportUiState(mode = mode, isStarting = true).showCancel)
            assertTrue(ImportUiState(mode = mode, isCancelling = true).showCancel)
            assertFalse(ImportUiState(mode = mode).showCancel)
            for (job in active) {
                val state = if (mode == ImportFormMode.NEW) {
                    ImportUiState(mode = mode, jobState = job)
                } else {
                    ImportUiState(mode = mode, updateLinks = listOf(UpdateLinkState("link", jobState = job)))
                }
                assertTrue(state.showCancel)
            }
        }
        assertFalse(ImportUiState(jobState = ImportJobState.Cancelled(0, 0)).showCancel)
        assertFalse(ImportUiState(jobState = ImportJobState.Failed("error", 0, 0)).showCancel)
    }

    @Test
    fun `download waits for resolved name`() {
        val state = ImportUiState(link = "https://disk.example/set", root = root)

        assertFalse(state.canStart)

        assertTrue(state.copy(sourceName = "set.bpmmeta").canStart)
    }

    @Test
    fun `sidecar download requires target folder`() {
        val state = ImportUiState(
            link = "https://disk.example/set.bpmmeta",
            root = root,
            sourceName = "set.bpmmeta",
            isSidecar = true,
        )

        assertFalse(state.canStart)

        assertTrue(state.copy(selectedFolderId = 7L).canStart)
    }

    @Test
    fun `inspection and running job block download`() {
        val state = ImportUiState(link = "https://disk.example/set", root = root, sourceName = "set")

        assertFalse(state.copy(isInspecting = true).canStart)
        assertFalse(state.copy(jobState = ImportJobState.Queued).canStart)
    }

    @Test
    fun `source and destination are locked while starting or running`() {
        val state = ImportUiState()
        assertTrue(state.canEdit)
        assertFalse(state.copy(isStarting = true).canEdit)
        assertFalse(state.copy(isCancelling = true).canEdit)
        assertFalse(state.copy(jobState = ImportJobState.Queued).canEdit)
        assertFalse(state.copy(jobState = ImportJobState.Cancelling).canEdit)
        assertTrue(state.copy(jobState = ImportJobState.Cancelled(0, 0)).canEdit)
    }

    @Test
    fun `registration hands over to queued state without enabling editing`() {
        val state = ImportUiState(
            mode = ImportFormMode.COLLECTION,
            isStarting = true,
            isInspecting = true,
            updateLinks = listOf(UpdateLinkState("first"), UpdateLinkState("second")),
        ).queued(setOf(1))
        assertFalse(state.isStarting)
        assertFalse(state.isInspecting)
        assertTrue(state.isRunning)
        assertFalse(state.canEdit)
        assertTrue(state.updateLinks[1].jobState is ImportJobState.Queued)
    }

    @Test
    fun `active collection chain blocks another start`() {
        val state = ImportUiState(
            mode = ImportFormMode.COLLECTION,
            root = root,
            sourceName = "Set",
            folderName = "Set",
            updateLinks = listOf(UpdateLinkState("link", jobState = ImportJobState.Queued)),
        )
        assertTrue(state.isRunning)
        assertFalse(state.canStartCollection)
    }

    @Test
    fun `failed job switches download to resume`() {
        val state = ImportUiState(
            link = "https://disk.example/set",
            root = root,
            sourceName = "set",
            jobState = ImportJobState.Failed("error", 0, 0),
        )

        assertFalse(state.canStart)
        assertTrue(state.canResume)
        assertTrue(state.copy(sourceName = null).canResume)
        val partial = state.copy(jobState = ImportJobState.CompletedWithErrors(2, 1, 0))
        assertFalse(partial.canStart)
        assertTrue(partial.canResume)
    }

    @Test
    fun `collection download waits for resolved name`() {
        val state = ImportUiState(
            folderName = "Set",
            root = root,
            updateLinks = listOf(UpdateLinkState("https://disk.example/set", preview = preview("Set"))),
        )

        assertFalse(state.canStartCollection)
        assertTrue(state.copy(sourceName = "Set").canStartCollection)
        assertFalse(
            state.copy(sourceName = "Set", updateLinks = emptyList()).canStartCollection,
        )
    }

    @Test
    fun `missing link or root blocks download`() {
        val named = ImportUiState(sourceName = "set", root = root)

        assertFalse(named.canStart)
        assertFalse(named.copy(link = "https://disk.example/set", root = null).canStart)
    }

    @Test
    fun `online collection can be added from every shared link`() {
        val state = ImportUiState(
            mode = ImportFormMode.COLLECTION,
            root = root,
            updateLinks = listOf(
                UpdateLinkState(
                    link = "https://disk.example/one",
                    preview = preview("One"),
                ),
                UpdateLinkState(
                    link = "https://disk.example/two",
                    preview = preview("Two"),
                ),
            ),
        )

        assertTrue(state.canAddOnlineCollection)
        assertFalse(state.copy(updateLinks = state.updateLinks.dropLast(1).map { it.copy(preview = null) }).canAddOnlineCollection)
    }

    @Test
    fun `online collection waits for preview to determine whether a target is needed`() {
        val state = ImportUiState(link = "https://disk.example/set", root = root)

        assertFalse(state.canAddOnlineCollection)
        assertTrue(state.copy(preview = preview("Set")).canAddOnlineCollection)
        assertFalse(state.copy(preview = preview("Metadata"), isSidecar = true).canAddOnlineCollection)
        assertTrue(state.copy(preview = preview("Metadata"), isSidecar = true, selectedFolderId = 7L).canAddOnlineCollection)
    }

    @Test
    fun `sidecar collection does not require a new folder name`() {
        val state = ImportUiState(
            root = root,
            sourceName = "Metadata",
            isSidecar = true,
            selectedFolderId = 7L,
            updateLinks = listOf(UpdateLinkState("https://disk.example/metadata", preview = preview("Metadata"))),
        )

        assertTrue(state.canStartCollection)
    }

    private fun preview(name: String) = ImportPreview(
        sourceKind = ImportSourceKind.DIRECTORY,
        sourceName = name,
        providerId = "fake",
        supportedFileCount = 1,
        unsupportedFileCount = 0,
        knownTotalBytes = null,
        directoriesCount = 0,
        isSidecarOnly = false,
    )
}
