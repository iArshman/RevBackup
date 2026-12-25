package com.revbackup.app.di

import android.content.Context
import com.revbackup.app.data.preferences.AppPreferencesRepository
import com.revbackup.app.service.AppEngineEnvironmentFactory
import com.revbackup.core.api.RevCloudFacade
import com.revbackup.core.api.RevEngine
import com.revbackup.core.api.RevScheduleFacade
import com.revbackup.core.api.RevSystemFacade
import com.revbackup.core.api.RevVaultFacade
import com.revbackup.engine.api.PlanBackupEngineUseCase
import com.revbackup.engine.api.StartBackupEngineUseCase
import com.revbackup.engine.api.StartRestoreEngineUseCase
import com.revbackup.engine.api.VerifyBackupEngineUseCase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideAppPreferencesRepository(
        @ApplicationContext context: Context
    ): AppPreferencesRepository = AppPreferencesRepository(context)

    @Provides
    @Singleton
    fun provideRevEngine(
        @ApplicationContext context: Context,
        prefsRepo: AppPreferencesRepository
    ): RevEngine = AppEngineEnvironmentFactory.getSharedEngine(context, prefsRepo)

    @Provides
    @Singleton
    fun provideRevVaultFacade(engine: RevEngine): RevVaultFacade = engine.vault

    @Provides
    @Singleton
    fun provideRevCloudFacade(engine: RevEngine): RevCloudFacade = engine.cloud

    @Provides
    @Singleton
    fun provideRevSystemFacade(engine: RevEngine): RevSystemFacade = engine.system

    @Provides
    @Singleton
    fun provideRevScheduleFacade(engine: RevEngine): RevScheduleFacade = engine.schedules

    @Provides
    fun providePlanBackupUseCase(engine: RevEngine): PlanBackupEngineUseCase =
        PlanBackupEngineUseCase(engine)

    @Provides
    fun provideStartBackupUseCase(engine: RevEngine): StartBackupEngineUseCase =
        StartBackupEngineUseCase(engine)

    @Provides
    fun provideStartRestoreUseCase(engine: RevEngine): StartRestoreEngineUseCase =
        StartRestoreEngineUseCase(engine)

    @Provides
    fun provideVerifyBackupUseCase(engine: RevEngine): VerifyBackupEngineUseCase =
        VerifyBackupEngineUseCase(engine)
}
