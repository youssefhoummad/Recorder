package app.recorder.di

import android.content.Context
import androidx.room.Room
import app.recorder.data.RecordingRepositoryImpl
import app.recorder.data.db.AppDatabase
import app.recorder.data.db.RecordingDao
import app.recorder.domain.RecordingRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DbModule {
    @Provides @Singleton
    fun db(@ApplicationContext c: Context): AppDatabase =
        Room.databaseBuilder(c, AppDatabase::class.java, "recorder.db").build()

    @Provides fun dao(db: AppDatabase): RecordingDao = db.recordingDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepoModule {
    @Binds abstract fun repo(impl: RecordingRepositoryImpl): RecordingRepository
}
