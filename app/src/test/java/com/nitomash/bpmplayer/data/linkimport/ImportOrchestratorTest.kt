package com.nitomash.bpmplayer.data.linkimport

import android.net.Uri
import com.nitomash.bpmplayer.data.db.entity.BpmSource
import com.nitomash.bpmplayer.data.db.entity.FolderEntity
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.music.FolderScanResult
import com.nitomash.bpmplayer.data.music.MusicRepository
import com.nitomash.bpmplayer.data.music.SidecarTrackRecord
import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRoot
import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRootRepository
import com.nitomash.bpmplayer.domain.linkimport.DownloadedFileVerifier
import com.nitomash.bpmplayer.domain.linkimport.ImportDestination
import com.nitomash.bpmplayer.domain.linkimport.ImportEntry
import com.nitomash.bpmplayer.domain.linkimport.ImportFileKind
import com.nitomash.bpmplayer.domain.linkimport.ImportJobId
import com.nitomash.bpmplayer.domain.linkimport.ImportJobSnapshot
import com.nitomash.bpmplayer.domain.linkimport.ImportJobStatus
import com.nitomash.bpmplayer.domain.linkimport.ImportJobStore
import com.nitomash.bpmplayer.domain.linkimport.ImportJobUpdate
import com.nitomash.bpmplayer.domain.linkimport.ImportLimits
import com.nitomash.bpmplayer.domain.linkimport.ImportNameKey
import com.nitomash.bpmplayer.domain.linkimport.ImportOutcome
import com.nitomash.bpmplayer.domain.linkimport.ImportOrigin
import com.nitomash.bpmplayer.domain.linkimport.ImportPlan
import com.nitomash.bpmplayer.domain.linkimport.ImportPlanBuilder
import com.nitomash.bpmplayer.domain.linkimport.ImportSourceKind
import com.nitomash.bpmplayer.domain.linkimport.PlannedDirectory
import com.nitomash.bpmplayer.domain.linkimport.PlannedFile
import com.nitomash.bpmplayer.domain.linkimport.PlaylistImportSupport
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkException
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkProvider
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkProviderRegistry
import com.nitomash.bpmplayer.domain.linkimport.RelativeImportPath
import com.nitomash.bpmplayer.domain.linkimport.RemoteDirectory
import com.nitomash.bpmplayer.domain.linkimport.RemoteDownload
import com.nitomash.bpmplayer.domain.linkimport.RemoteFile
import com.nitomash.bpmplayer.domain.linkimport.RemoteItem
import com.nitomash.bpmplayer.domain.linkimport.RemotePage
import com.nitomash.bpmplayer.domain.linkimport.SkipReason
import com.nitomash.bpmplayer.domain.linkimport.SkippedRemoteFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream

class ImportOrchestratorTest {

    @Test
    fun `source without supported files fails before indexing`() {
        val destination = FakeDestination()
        val error = runCatching { runImport(destination, plan()) }.exceptionOrNull()

        assertTrue(error is PublicLinkException.Protocol)
        assertTrue(destination.createdFiles.isEmpty())
    }

    private class FakeNode(
        var name: String,
        val uri: String,
        var size: Long?,
        val isDirectory: Boolean,
    )

    private class FakeDestination : ImportDestination {
        val nodes = mutableMapOf<String, MutableList<FakeNode>>()
        val createdDirectories = mutableListOf<String>()
        val createdFiles = mutableListOf<String>()
        val renamed = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        private var nextId = 0

        fun add(parent: String, name: String, size: Long? = null, isDirectory: Boolean = false): FakeNode {
            val node = FakeNode(name, "doc:${nextId++}", size, isDirectory)
            nodes.getOrPut(parent) { mutableListOf() } += node
            return node
        }

        private fun allNodes(): List<FakeNode> = nodes.values.flatten()

        override suspend fun findChild(parent: String, name: String): String? =
            nodes[parent].orEmpty().firstOrNull { ImportNameKey.matches(it.name, name) }?.uri

        override suspend fun listChildren(parent: String): List<ImportEntry> =
            nodes[parent].orEmpty()
                .filter { !it.isDirectory }
                .map { ImportEntry(it.name, it.uri, it.size) }

        override suspend fun sizeOf(entry: String): Long? =
            allNodes().firstOrNull { it.uri == entry }?.size

        override suspend fun createDirectory(parent: String, name: String): String {
            createdDirectories += name
            return add(parent, name, isDirectory = true).uri
        }

        override suspend fun createFile(parent: String, name: String, mimeType: String): String {
            createdFiles += name
            return add(parent, name).uri
        }

        override suspend fun openOutput(entry: String): OutputStream {
            val node = allNodes().first { it.uri == entry }
            return object : ByteArrayOutputStream() {
                override fun close() {
                    node.size = size().toLong()
                    super.close()
                }
            }
        }

        override suspend fun rename(entry: String, name: String): Boolean {
            renamed += name
            allNodes().firstOrNull { it.uri == entry }?.name = name
            return true
        }

        override suspend fun delete(entry: String): Boolean {
            deleted += entry
            nodes.values.forEach { list -> list.removeAll { it.uri == entry } }
            return true
        }
    }

    private class FakeProvider : PublicLinkProvider {
        override val id = "fake"
        lateinit var root: RemoteItem
        var copySize: Int? = null
        var beforeCopyProgress: () -> Unit = {}

        override fun canHandle(link: String): Boolean = link == "https://fake/collection"

        override suspend fun inspect(link: String): RemoteItem = root

        override suspend fun listChildren(directory: RemoteDirectory, pageToken: String?): RemotePage =
            error("not used")

        override suspend fun openDownload(file: RemoteFile): RemoteDownload = object : RemoteDownload {
            override val contentLength: Long? = file.sizeBytes
            override val mimeType: String? = file.mimeType

            override suspend fun copyTo(output: OutputStream, onBytesCopied: suspend (Long) -> Unit) {
                val bytes = ByteArray(copySize ?: file.sizeBytes?.toInt() ?: 1) { 1 }
                output.write(bytes)
                beforeCopyProgress()
                onBytesCopied(bytes.size.toLong())
            }

            override fun close() = Unit
        }
    }

    private class FakeRegistry(private val provider: FakeProvider) : PublicLinkProviderRegistry {
        override fun find(link: String): PublicLinkProvider? = provider.takeIf { it.canHandle(link) }
        override fun findById(id: String): PublicLinkProvider? = provider.takeIf { it.id == id }
    }

    private class FakePlanBuilder : ImportPlanBuilder {
        lateinit var plan: ImportPlan
        override suspend fun build(root: RemoteItem, limits: ImportLimits): ImportPlan = plan
    }

    private class FakeRoots : AppLibraryRootRepository {
        override suspend fun getRoot(): AppLibraryRoot = AppLibraryRoot("tree:root", "Root")
        override suspend fun saveRoot(uri: String, displayName: String): AppLibraryRoot = error("not used")
        override suspend fun clearRoot() = error("not used")
    }

    private class FakeVerifier : DownloadedFileVerifier {
        override suspend fun verify(entry: String, kind: ImportFileKind): Boolean = true
    }

    private class FakePlaylistImport : PlaylistImportSupport {
        var called = false
        override suspend fun import(files: List<PlannedFile>, downloadedUris: Map<String, String>): Int {
            called = true
            return 0
        }
    }

    private class FakeJobStore : ImportJobStore {
        var status: ImportJobStatus? = null
        var snapshot: ImportJobSnapshot? = null
        val updates = mutableListOf<ImportJobUpdate>()

        override suspend fun create(jobId: ImportJobId, chainId: String, link: String, targetFolderName: String?) = Unit
        override suspend fun get(jobId: ImportJobId): ImportJobSnapshot? = snapshot
        override suspend fun active(): ImportJobSnapshot? = null
        override suspend fun getStatus(jobId: ImportJobId): ImportJobStatus? = status
        override suspend fun getLink(jobId: ImportJobId): String? = null
        override suspend fun update(jobId: ImportJobId, update: ImportJobUpdate) {
            status = update.status ?: status
            updates += update
        }
        override suspend fun cancelActiveChain(chainId: String) = Unit
        override suspend fun requestCancellation(chainId: String) = Unit
        override suspend fun finishActiveChain(chainId: String, status: ImportJobStatus, message: String?) = Unit
        override fun observe(jobId: ImportJobId): Flow<ImportJobSnapshot?> = emptyFlow()
    }

    private class FakeMusicRepository : MusicRepository {
        var onAddFolder: () -> Unit = {}
        var addedTracks = 0
        var linkedFiles: List<PlannedFile>? = null
        var linkedSizes: Map<String, Long>? = null
        override fun observeFolders(): Flow<List<FolderEntity>> = error("not used")
        override fun observeTracks(): Flow<List<TrackEntity>> = error("not used")
        override fun observeNetworkPlaybackTrackIds(): Flow<Set<Long>> = error("not used")
        override fun observeById(id: Long): Flow<TrackEntity?> = error("not used")
        override suspend fun getById(id: Long): TrackEntity? = error("not used")
        override suspend fun getTracksWithBpm(): List<TrackEntity> = error("not used")
        override suspend fun getFolders(): List<FolderEntity> = error("not used")
        override suspend fun getFolder(id: Long): FolderEntity? = error("not used")
        override suspend fun getByFolder(folderId: Long): List<TrackEntity> = error("not used")
        override suspend fun addFolder(uri: Uri): FolderScanResult {
            onAddFolder()
            return FolderScanResult(7L, 0, addedTracks)
        }
        override suspend fun addSourceLinks(folderId: Long, links: List<String>) = Unit
        override suspend fun linkRemoteTracks(folderId: Long, files: List<PlannedFile>, localSizes: Map<String, Long>) {
            assertEquals(7L, folderId)
            linkedFiles = files
            linkedSizes = localSizes
        }
        override suspend fun renameFolder(folderId: Long, displayName: String) = Unit
        override suspend fun removeFolder(folderId: Long) = error("not used")
        override suspend fun rescanFolder(folderId: Long): FolderScanResult? = error("not used")
        override suspend fun updateBpm(trackId: Long, bpm: Double, source: BpmSource) = error("not used")
        override suspend fun updateDurationIfUnknown(trackId: Long, durationMs: Long) = Unit
        override suspend fun updateBpmBatch(updates: Map<Long, Double>, source: BpmSource): Set<Long> =
            error("not used")
        override suspend fun updateBpmBatches(updates: Map<BpmSource, Map<Long, Double>>): Set<Long> =
            error("not used")
        override suspend fun buildSidecarRecords(folderId: Long): List<SidecarTrackRecord> = error("not used")
        override suspend fun applySidecarRecords(folderId: Long, records: List<SidecarTrackRecord>) =
            error("not used")
        override suspend fun importSidecarFile(folderId: Long, fileUri: Uri): Int = error("not used")
        override suspend fun exportSidecarFile(folderId: Long, fileUri: Uri): Boolean = error("not used")
    }

    private fun file(name: String, size: Long, parent: String = ""): PlannedFile {
        val relative = if (parent.isEmpty()) name else "$parent/$name"
        return PlannedFile(
            source = RemoteFile("fake", "f1", name, null, size, "audio/mpeg"),
            relativePath = RelativeImportPath.of(relative)!!,
            kind = ImportFileKind.AUDIO,
        )
    }

    private fun directory(name: String): PlannedDirectory =
        PlannedDirectory(RelativeImportPath.of(name)!!)

    private fun plan(file: PlannedFile? = null, directory: PlannedDirectory? = null): ImportPlan =
        ImportPlan(
            sourceName = "Collection",
            sourceKind = ImportSourceKind.DIRECTORY,
            directories = listOfNotNull(directory),
            files = listOfNotNull(file),
            skippedFiles = emptyList(),
        )

    private fun runImport(
        destination: FakeDestination,
        plan: ImportPlan,
        jobStore: FakeJobStore = FakeJobStore(),
        copySize: Int? = null,
        verifier: DownloadedFileVerifier = FakeVerifier(),
        beforeCopyProgress: () -> Unit = {},
        music: FakeMusicRepository = FakeMusicRepository(),
        playlists: FakePlaylistImport = FakePlaylistImport(),
    ): ImportOutcome.Success {
        val provider = FakeProvider().apply {
            root = RemoteDirectory("fake", "root", "Collection")
            this.copySize = copySize
            this.beforeCopyProgress = beforeCopyProgress
        }
        val orchestrator = ImportOrchestrator(
            roots = FakeRoots(),
            providers = FakeRegistry(provider),
            planBuilder = FakePlanBuilder().apply { this.plan = plan },
            destination = destination,
            verifier = verifier,
            musicRepository = music,
            playlistImport = playlists,
            jobStore = jobStore,
            limits = ImportLimits(),
        )
        return runBlocking {
            orchestrator.run(
                jobId = ImportJobId("job"),
                link = "https://fake/collection",
                targetFolderName = null,
                targetDirectoryUri = "tree:target",
                onProgress = {},
            ) as ImportOutcome.Success
        }
    }

    @Test
    fun `completed import records audio and sidecar types`() {
        val sidecar = file("collection.bpmmeta", 10L).copy(kind = ImportFileKind.SIDECAR)
        val audio = file("track.mp3", 10L)
        listOf(
            listOf(sidecar) to false,
            listOf(audio, sidecar) to true,
            listOf(audio) to true,
        ).forEach { (files, hasAudio) ->
            val jobStore = FakeJobStore()
            runImport(FakeDestination(), plan().copy(files = files), jobStore = jobStore)

            val result = jobStore.updates.last()
            assertEquals(hasAudio, result.hasAudio)
            assertEquals(sidecar in files, result.hasBpmmeta)
        }
    }

    @Test
    fun `completed import reports newly inserted tracks instead of processed files`() {
        listOf(0, 2).forEach { newlyAdded ->
            val jobStore = FakeJobStore()
            val music = FakeMusicRepository().apply { addedTracks = newlyAdded }
            val remote = file("track.mp3", 10L)
            val destination = FakeDestination().apply { add("tree:target", "track.mp3", size = 10L) }

            runImport(destination, plan(remote), jobStore = jobStore, music = music)

            assertEquals(newlyAdded, jobStore.updates.last().addedTracks)
            assertEquals(true, jobStore.updates.last().hasAudio)
        }
    }

    @Test
    fun `network update passes scanned local file and size for linking`() {
        val destination = FakeDestination().apply { add("tree:target", "track.mp3", size = 100L) }
        val remote = file("track.mp3", 100L)
        val music = FakeMusicRepository()
        val jobStore = FakeJobStore().apply {
            snapshot = ImportJobSnapshot(
                id = ImportJobId("job"), chainId = "chain", link = null, targetFolderName = null,
                status = ImportJobStatus.QUEUED, sourceName = null, destinationUri = null, folderId = 0,
                currentPath = null, completedFiles = 0, totalFiles = 0, downloadedBytes = 0,
                totalBytes = null, downloadedFiles = 0, skippedFiles = 0, errorMessage = null,
                origin = ImportOrigin.UPDATE,
            )
        }

        runImport(destination, plan(remote), jobStore = jobStore, music = music)

        assertEquals(listOf(remote), music.linkedFiles)
        assertEquals(listOf(100L), music.linkedSizes?.values?.toList())
    }

    @Test
    fun `decomposed remote file uses composed local file`() {
        val decomposed = "The Mari\u0301as - Hush.mp3"
        val composed = "The Marías - Hush.mp3"
        val destination = FakeDestination().apply { add("tree:target", composed, size = 100L) }

        val outcome = runImport(destination, plan(file(decomposed, 100L)))

        assertEquals(1, outcome.upToDateFiles)
        assertEquals(0, outcome.downloadedFiles)
        assertTrue(destination.createdFiles.isEmpty())
        assertTrue(destination.renamed.isEmpty())
        assertTrue(destination.deleted.isEmpty())
        assertEquals(listOf(composed), destination.nodes["tree:target"]!!.map { it.name })
    }

    @Test
    fun `decomposed remote directory uses composed local directory`() {
        val decomposed = "Mari\u0301as"
        val composed = "Marías"
        val destination = FakeDestination()
        val existing = destination.add("tree:target", composed, isDirectory = true)
        destination.add(existing.uri, "track.mp3", size = 50L)

        val outcome = runImport(
            destination,
            plan(file("track.mp3", 50L, parent = decomposed), directory(decomposed)),
        )

        assertEquals(1, outcome.upToDateFiles)
        assertEquals(0, outcome.downloadedFiles)
        assertTrue(destination.createdDirectories.isEmpty())
    }

    @Test
    fun `ambiguous canonical local names fail without replacing either file`() {
        val decomposed = "The Mari\u0301as - Hush.mp3"
        val composed = "The Marías - Hush.mp3"
        val destination = FakeDestination().apply {
            add("tree:target", composed, size = 100L)
            add("tree:target", decomposed, size = 100L)
        }

        val error = runCatching { runImport(destination, plan(file(decomposed, 100L))) }.exceptionOrNull()

        assertTrue(error is PublicLinkException.Protocol)
        assertTrue(destination.deleted.isEmpty())
        assertEquals(2, destination.nodes["tree:target"]!!.size)
    }

    @Test
    fun `different size replaces the file found by canonical key`() {
        val decomposed = "The Mari\u0301as - Hush.mp3"
        val composed = "The Marías - Hush.mp3"
        val destination = FakeDestination().apply { add("tree:target", composed, size = 99L) }

        val outcome = runImport(destination, plan(file(decomposed, 100L)))

        assertEquals(1, outcome.downloadedFiles)
        assertEquals(0, outcome.upToDateFiles)
        assertEquals(1, destination.deleted.size)
        assertEquals(listOf(decomposed), destination.nodes["tree:target"]!!.map { it.name })
    }

    @Test
    fun `unsupported files are absent from skipped and total counts`() {
        val destination = FakeDestination().apply { add("tree:target", "track.mp3", size = 100L) }
        val skipped = SkippedRemoteFile(
            RelativeImportPath.of("cover.jpg")!!,
            SkipReason.UNSUPPORTED_FORMAT,
        )
        val store = FakeJobStore()

        val outcome = runImport(
            destination,
            plan(file("track.mp3", 100L)).copy(skippedFiles = listOf(skipped)),
            store,
        )

        assertEquals(1, outcome.upToDateFiles)
        assertEquals(0, outcome.skippedFiles)
        assertEquals(1, store.updates.first { it.totalFiles != null }.totalFiles)
        assertEquals(0, store.updates.last { it.skippedFiles != null }.skippedFiles)
    }

    @Test
    fun `download progress is stored while copying the current file`() {
        val store = FakeJobStore()
        runImport(FakeDestination(), plan(file("track.mp3", 100L)), store)
        val indexing = store.updates.indexOfFirst { it.status == ImportJobStatus.INDEXING }
        assertTrue(store.updates.take(indexing).any { it.currentPath == "track.mp3" && it.downloadedBytes == 100L })
    }

    @Test
    fun `rejected file completes with errors and retains partial counts`() = runBlocking {
        val provider = FakeProvider().apply { root = RemoteDirectory("fake", "root", "Collection") }
        val store = FakeJobStore()
        val orchestrator = ImportOrchestrator(
            roots = FakeRoots(), providers = FakeRegistry(provider),
            planBuilder = FakePlanBuilder().apply { this.plan = this@ImportOrchestratorTest.plan(file("track.mp3", 100L)) },
            destination = FakeDestination(),
            verifier = object : DownloadedFileVerifier {
                override suspend fun verify(entry: String, kind: ImportFileKind) = false
            },
            musicRepository = FakeMusicRepository(), playlistImport = FakePlaylistImport(),
            jobStore = store, limits = ImportLimits(),
        )

        val outcome = orchestrator.run(ImportJobId("job"), "https://fake/collection", null, "tree:target") {}

        assertEquals(ImportOutcome.CompletedWithErrors, outcome)
        assertEquals(ImportJobStatus.COMPLETED_WITH_ERRORS, store.status)
        assertEquals(1, store.updates.last().skippedFiles)
    }

    @Test
    fun `incomplete download preserves existing file`() {
        val destination = FakeDestination()
        val original = destination.add("tree:target", "track.mp3", size = 99L)

        val error = runCatching {
            runImport(destination, plan(file("track.mp3", 100L)), copySize = 50)
        }.exceptionOrNull()

        assertTrue(error is PublicLinkException.Protocol)
        assertEquals(listOf(original), destination.nodes["tree:target"])
        assertEquals("track.mp3", original.name)
        assertEquals(99L, original.size)
        assertTrue(original.uri !in destination.deleted)
    }

    @Test
    fun `cancellation during copying removes temporary file and preserves original`() {
        val destination = FakeDestination()
        val original = destination.add("tree:target", "track.mp3", size = 99L)
        val store = FakeJobStore()

        val error = runCatching {
            runImport(destination, plan(file("track.mp3", 100L)), store, beforeCopyProgress = {
                store.status = ImportJobStatus.CANCELLING
            })
        }.exceptionOrNull()

        assertTrue(error is CancellationException)
        assertEquals(listOf(original), destination.nodes["tree:target"])
        assertEquals("track.mp3", original.name)
        assertEquals(99L, original.size)
        assertTrue(original.uri !in destination.deleted)
        assertEquals(1, destination.deleted.size)
    }

    @Test
    fun `cancellation during indexing prevents importing playlists`() {
        val store = FakeJobStore()
        val music = FakeMusicRepository().apply { onAddFolder = { store.status = ImportJobStatus.CANCELLING } }
        val playlists = FakePlaylistImport()

        val error = runCatching {
            runImport(FakeDestination(), plan(file("track.mp3", 100L)), store, music = music, playlists = playlists)
        }.exceptionOrNull()

        assertTrue(error is CancellationException)
        assertTrue(!playlists.called)
        assertTrue(store.updates.none { it.status == ImportJobStatus.COMPLETED })
    }

    @Test
    fun `invalid existing file with matching size is downloaded again`() {
        val destination = FakeDestination()
        val original = destination.add("tree:target", "track.mp3", size = 100L)
        val verifier = object : DownloadedFileVerifier {
            override suspend fun verify(entry: String, kind: ImportFileKind): Boolean = entry != original.uri
        }

        val outcome = runImport(destination, plan(file("track.mp3", 100L)), verifier = verifier)

        assertEquals(1, outcome.downloadedFiles)
        assertEquals(0, outcome.upToDateFiles)
        assertTrue(original.uri in destination.deleted)
        assertEquals(listOf("track.mp3"), destination.nodes["tree:target"]!!.map { it.name })
    }
}
