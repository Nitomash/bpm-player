package com.nitomash.bpmplayer.di

import com.nitomash.bpmplayer.domain.linkimport.ImportDestination

import android.content.Context
import androidx.room.Room
import com.nitomash.bpmplayer.data.bpm.AutoBpmDetector
import com.nitomash.bpmplayer.data.bpm.BpmAudioDecoder
import com.nitomash.bpmplayer.data.bpm.BpmDetectionDispatcher
import com.nitomash.bpmplayer.data.bpm.PcmBpmDetector
import com.nitomash.bpmplayer.data.db.BpmDatabase
import com.nitomash.bpmplayer.data.db.dao.FolderDao
import com.nitomash.bpmplayer.data.db.dao.ImportJobDao
import com.nitomash.bpmplayer.data.db.dao.PlaylistDao
import com.nitomash.bpmplayer.data.db.dao.TagDao
import com.nitomash.bpmplayer.data.db.dao.TrackDao
import com.nitomash.bpmplayer.data.db.dao.TrackSourceDao
import com.nitomash.bpmplayer.data.db.dao.TrackTagDao
import com.nitomash.bpmplayer.data.music.FolderScanner
import com.nitomash.bpmplayer.data.music.MusicRepository
import com.nitomash.bpmplayer.data.music.MusicRepositoryImpl
import com.nitomash.bpmplayer.data.music.SidecarStore
import com.nitomash.bpmplayer.data.music.SidecarSyncManager
import com.nitomash.bpmplayer.data.music.TagBatchApplier
import com.nitomash.bpmplayer.data.music.TrackContentResolver
import com.nitomash.bpmplayer.data.playlist.PlaylistRepository
import com.nitomash.bpmplayer.data.playlist.PlaylistRepositoryImpl
import com.nitomash.bpmplayer.data.settings.SettingsRepository
import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRootRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CloseableCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.Semaphore
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): BpmDatabase =
        Room.databaseBuilder(context, BpmDatabase::class.java, "bpm_player.db")
            .addMigrations(
                BpmDatabase.MIGRATION_1_2,
                BpmDatabase.MIGRATION_2_3,
                BpmDatabase.MIGRATION_3_4,
                BpmDatabase.MIGRATION_4_5,
                BpmDatabase.MIGRATION_5_6,
                BpmDatabase.MIGRATION_6_7,
                BpmDatabase.MIGRATION_7_8,
                BpmDatabase.MIGRATION_8_9,
                BpmDatabase.MIGRATION_9_10,
                BpmDatabase.MIGRATION_10_11,
                BpmDatabase.MIGRATION_11_12,
                BpmDatabase.MIGRATION_12_13,
                BpmDatabase.MIGRATION_13_14,
                BpmDatabase.MIGRATION_14_15,
                BpmDatabase.MIGRATION_15_16,
                BpmDatabase.MIGRATION_16_17,
                BpmDatabase.MIGRATION_17_19,
                BpmDatabase.MIGRATION_18_19,
                BpmDatabase.MIGRATION_19_20,
                BpmDatabase.MIGRATION_20_21,
                BpmDatabase.MIGRATION_21_22,
                BpmDatabase.MIGRATION_22_23,
                BpmDatabase.MIGRATION_23_24,
                BpmDatabase.MIGRATION_24_25,
                BpmDatabase.MIGRATION_25_26,
            )
            .build()

    @Provides
    fun provideFolderDao(database: BpmDatabase): FolderDao = database.folderDao()

    @Provides
    fun provideTrackDao(database: BpmDatabase): TrackDao = database.trackDao()

    @Provides
    fun provideTrackSourceDao(database: BpmDatabase): TrackSourceDao = database.trackSourceDao()

    @Provides
    fun provideTagDao(database: BpmDatabase): TagDao = database.tagDao()

    @Provides
    fun provideTrackTagDao(database: BpmDatabase): TrackTagDao = database.trackTagDao()

    @Provides
    fun providePlaylistDao(database: BpmDatabase): PlaylistDao = database.playlistDao()

    @Provides
    fun provideImportJobDao(database: BpmDatabase): ImportJobDao = database.importJobDao()

    @Provides
    @Singleton
    fun providePlaylistRepository(playlistDao: PlaylistDao): PlaylistRepository =
        PlaylistRepositoryImpl(playlistDao)

    @Provides
    @Singleton
    fun provideFolderScanner(@ApplicationContext context: Context): FolderScanner =
        FolderScanner(context.contentResolver)

    @Provides
    @Singleton
    fun provideSidecarStore(
        @ApplicationContext context: Context,
        folderScanner: FolderScanner,
    ): SidecarStore = SidecarStore(context.contentResolver, folderScanner)

    @Provides
    @Singleton
    fun providePcmBpmDetector(): PcmBpmDetector = PcmBpmDetector()

    @Provides
    @Singleton
    fun provideBpmAudioDecoder(): BpmAudioDecoder = BpmAudioDecoder()

    @OptIn(ExperimentalCoroutinesApi::class)
    @Provides
    @Singleton
    fun provideBpmDispatcher(): CloseableCoroutineDispatcher = BpmDetectionDispatcher.create()

    @Provides
    @Singleton
    fun provideBpmSemaphore(): Semaphore = Semaphore(BpmDetectionDispatcher.permits)

    @OptIn(ExperimentalCoroutinesApi::class)
    @Provides
    @Singleton
    fun provideAutoBpmDetector(
        @ApplicationContext context: Context,
        audioDecoder: BpmAudioDecoder,
        pcmBpmDetector: PcmBpmDetector,
        settingsRepository: SettingsRepository,
        trackContentResolver: TrackContentResolver,
        dispatcher: CloseableCoroutineDispatcher,
        semaphore: Semaphore,
    ): AutoBpmDetector =
        AutoBpmDetector(context, audioDecoder, pcmBpmDetector, settingsRepository, trackContentResolver, dispatcher, semaphore)

    @Provides
    @Singleton
    fun provideMusicRepository(
        database: BpmDatabase,
        folderDao: FolderDao,
        trackDao: TrackDao,
        trackSourceDao: TrackSourceDao,
        trackTagDao: TrackTagDao,
        folderScanner: FolderScanner,
        sidecarStore: SidecarStore,
        tagBatchApplier: TagBatchApplier,
        appLibraryRootRepository: AppLibraryRootRepository,
        importDestination: ImportDestination,
    ): MusicRepository = MusicRepositoryImpl(
        database = database,
        folderDao = folderDao,
        trackDao = trackDao,
        trackSourceDao = trackSourceDao,
        trackTagDao = trackTagDao,
        folderScanner = folderScanner,
        sidecarStore = sidecarStore,
        tagBatchApplier = tagBatchApplier,
        appLibraryRootRepository = appLibraryRootRepository,
        importDestination = importDestination,
    )
}

