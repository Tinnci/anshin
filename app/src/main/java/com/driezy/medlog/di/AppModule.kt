package com.driezy.medlog.di

import android.content.Context
import androidx.room.Room
import com.driezy.medlog.capability.ai.AiApiKeyStore
import com.driezy.medlog.capability.ai.AndroidKeystoreAiApiKeyStore
import com.driezy.medlog.capability.bpx1.AndroidBpx1BleClient
import com.driezy.medlog.capability.bpx1.AndroidKeystoreBpx1DeviceStore
import com.driezy.medlog.capability.bpx1.Bpx1BleClient
import com.driezy.medlog.capability.bpx1.Bpx1DeviceStore
import com.driezy.medlog.capability.reminders.AndroidReminderReconciler
import com.driezy.medlog.capability.reminders.WorkManagerReminderReconciliationQueue
import com.driezy.medlog.capability.update.remote.AppUpdateService
import com.driezy.medlog.capability.update.remote.GitHubReleaseClient
import com.driezy.medlog.capability.voice.VoiceInputController
import com.driezy.medlog.capability.voice.doubao.DoubaoVoiceInputController
import com.driezy.medlog.capability.widgets.GlanceWidgetRefresher
import com.driezy.medlog.capability.widgets.WidgetRefresher
import com.driezy.medlog.data.local.AiAnalysisCacheDao
import com.driezy.medlog.data.local.AiUsageEventDao
import com.driezy.medlog.data.local.DrugCatalogAssets
import com.driezy.medlog.data.local.HealthRecordDao
import com.driezy.medlog.data.local.MedLogDatabase
import com.driezy.medlog.data.local.MedicationDao
import com.driezy.medlog.data.local.MedicationLogDao
import com.driezy.medlog.data.local.RoomTransactionRunner
import com.driezy.medlog.data.local.SymptomLogDao
import com.driezy.medlog.data.local.TransactionRunner
import com.driezy.medlog.data.repository.AiCacheRepository
import com.driezy.medlog.data.repository.AiCacheRepositoryImpl
import com.driezy.medlog.data.repository.AiPreferences
import com.driezy.medlog.data.repository.AppearancePreferences
import com.driezy.medlog.data.repository.DrugRepository
import com.driezy.medlog.data.repository.DrugRepositoryImpl
import com.driezy.medlog.data.repository.FeaturePreferences
import com.driezy.medlog.data.repository.HealthRepository
import com.driezy.medlog.data.repository.HealthRepositoryImpl
import com.driezy.medlog.data.repository.LogRepository
import com.driezy.medlog.data.repository.LogRepositoryImpl
import com.driezy.medlog.data.repository.MedicationRepository
import com.driezy.medlog.data.repository.MedicationRepositoryImpl
import com.driezy.medlog.data.repository.OnboardingPreferences
import com.driezy.medlog.data.repository.ReminderPreferences
import com.driezy.medlog.data.repository.SymptomRepository
import com.driezy.medlog.data.repository.SymptomRepositoryImpl
import com.driezy.medlog.data.repository.UpdatePreferences
import com.driezy.medlog.data.repository.UserPreferencesRepository
import com.driezy.medlog.data.repository.WidgetPreferences
import com.driezy.medlog.domain.ReminderPlanner
import com.driezy.medlog.domain.ReminderReconciler
import com.driezy.medlog.domain.ReminderReconciliationQueue
import com.driezy.medlog.domain.SystemDefaultClock
import com.driezy.medlog.interaction.DrugAliasNormalizer
import com.driezy.medlog.interaction.normalizeDrugKey
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.time.Clock
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): MedLogDatabase = Room.databaseBuilder(
        context,
        MedLogDatabase::class.java,
        "medlog.db",
    )
        .addMigrations(
            MedLogDatabase.MIGRATION_5_6,
            MedLogDatabase.MIGRATION_6_7,
            MedLogDatabase.MIGRATION_7_8,
            MedLogDatabase.MIGRATION_8_9,
            MedLogDatabase.MIGRATION_9_10,
            MedLogDatabase.MIGRATION_10_11,
            MedLogDatabase.MIGRATION_11_12,
            MedLogDatabase.MIGRATION_12_13,
            MedLogDatabase.MIGRATION_13_14,
            MedLogDatabase.MIGRATION_14_15,
            MedLogDatabase.MIGRATION_15_16,
            MedLogDatabase.MIGRATION_16_17,
            MedLogDatabase.MIGRATION_17_18,
            MedLogDatabase.MIGRATION_18_19,
        )
        .build()

    @Provides
    fun provideMedicationDao(db: MedLogDatabase): MedicationDao = db.medicationDao()

    @Provides
    fun provideMedicationLogDao(db: MedLogDatabase): MedicationLogDao = db.medicationLogDao()

    @Provides
    fun provideSymptomLogDao(db: MedLogDatabase): SymptomLogDao = db.symptomLogDao()

    @Provides
    fun provideHealthRecordDao(db: MedLogDatabase): HealthRecordDao = db.healthRecordDao()

    @Provides
    fun provideAiAnalysisCacheDao(db: MedLogDatabase): AiAnalysisCacheDao = db.aiAnalysisCacheDao()

    @Provides
    fun provideAiUsageEventDao(db: MedLogDatabase): AiUsageEventDao = db.aiUsageEventDao()

    @Provides
    @Singleton
    fun provideDrugAliasNormalizer(@ApplicationContext context: Context): DrugAliasNormalizer {
        val names = runCatching { DrugCatalogAssets.names(context) }.getOrDefault(emptyMap())
        val aliases = names.flatMap { (canonical, record) ->
            record.aliases.map { it to canonical }
        }.toMap()
        val starterAliases = names.filterValues { it.starter }.flatMap { (canonical, record) ->
            record.localized.values.map { it to canonical }
        }.toMap()
        val reviewedAliases = aliases + starterAliases
        val reviewedOwners = reviewedAliases.keys.map { it.normalizeDrugKey() }.toSet()
        val referenceAliases = names.filterValues { !it.starter }.flatMap { (canonical, record) ->
            record.localized.values.map { it.normalizeDrugKey() to canonical }
        }.groupBy({ it.first }, { it.second })
            .mapNotNull { (alias, owners) ->
                val owner = owners.distinct().singleOrNull()
                owner?.takeIf { alias !in reviewedOwners }?.let { alias to it }
            }.toMap()
        return DrugAliasNormalizer(reviewedAliases + referenceAliases)
    }

    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    @Provides
    @Singleton
    fun provideClock(): Clock = SystemDefaultClock

    @Provides
    @Singleton
    fun provideReminderPlanner(clock: Clock): ReminderPlanner = ReminderPlanner(clock)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindMedicationRepository(impl: MedicationRepositoryImpl): MedicationRepository

    @Binds
    @Singleton
    abstract fun bindLogRepository(impl: LogRepositoryImpl): LogRepository

    @Binds
    @Singleton
    abstract fun bindDrugRepository(impl: DrugRepositoryImpl): DrugRepository

    @Binds
    @Singleton
    abstract fun bindSymptomRepository(impl: SymptomRepositoryImpl): SymptomRepository

    @Binds
    @Singleton
    abstract fun bindHealthRepository(impl: HealthRepositoryImpl): HealthRepository

    @Binds
    @Singleton
    abstract fun bindAiApiKeyStore(impl: AndroidKeystoreAiApiKeyStore): AiApiKeyStore

    @Binds
    @Singleton
    abstract fun bindBpx1DeviceStore(impl: AndroidKeystoreBpx1DeviceStore): Bpx1DeviceStore

    @Binds
    @Singleton
    abstract fun bindBpx1BleClient(impl: AndroidBpx1BleClient): Bpx1BleClient

    @Binds
    @Singleton
    abstract fun bindWidgetRefresher(impl: GlanceWidgetRefresher): WidgetRefresher

    @Binds
    @Singleton
    abstract fun bindReminderReconciler(impl: AndroidReminderReconciler): ReminderReconciler

    @Binds
    @Singleton
    abstract fun bindReminderReconciliationQueue(
        impl: WorkManagerReminderReconciliationQueue,
    ): ReminderReconciliationQueue

    @Binds
    abstract fun bindAppearancePreferences(impl: UserPreferencesRepository): AppearancePreferences

    @Binds
    abstract fun bindReminderPreferences(impl: UserPreferencesRepository): ReminderPreferences

    @Binds
    abstract fun bindFeaturePreferences(impl: UserPreferencesRepository): FeaturePreferences

    @Binds
    abstract fun bindAiPreferences(impl: UserPreferencesRepository): AiPreferences

    @Binds
    abstract fun bindWidgetPreferences(impl: UserPreferencesRepository): WidgetPreferences

    @Binds
    abstract fun bindOnboardingPreferences(impl: UserPreferencesRepository): OnboardingPreferences

    @Binds
    abstract fun bindUpdatePreferences(impl: UserPreferencesRepository): UpdatePreferences

    @Binds
    @Singleton
    abstract fun bindAppUpdateService(impl: GitHubReleaseClient): AppUpdateService

    @Binds
    @Singleton
    abstract fun bindTransactionRunner(impl: RoomTransactionRunner): TransactionRunner

    @Binds
    @Singleton
    abstract fun bindVoiceInputController(impl: DoubaoVoiceInputController): VoiceInputController

    companion object {
        @Provides
        @Singleton
        fun provideAiCacheRepository(cacheDao: AiAnalysisCacheDao, usageEventDao: AiUsageEventDao): AiCacheRepository =
            AiCacheRepositoryImpl(cacheDao, usageEventDao)
    }
}
