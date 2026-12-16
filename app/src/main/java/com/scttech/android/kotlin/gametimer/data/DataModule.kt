package com.scttech.android.kotlin.gametimer.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import com.scttech.android.kotlin.gametimer.background.AlarmWakeScheduler
import com.scttech.android.kotlin.gametimer.background.AndroidReadinessChecker
import com.scttech.android.kotlin.gametimer.background.ReadinessChecker
import com.scttech.android.kotlin.gametimer.background.BackgroundLauncher
import com.scttech.android.kotlin.gametimer.background.ServiceBackgroundLauncher
import com.scttech.android.kotlin.gametimer.background.SessionNotifications
import com.scttech.android.kotlin.gametimer.background.SessionStatusRelay
import com.scttech.android.kotlin.gametimer.device.MulticastTvDiscovery
import com.scttech.android.kotlin.gametimer.domain.device.Enforcer
import com.scttech.android.kotlin.gametimer.domain.device.PlugClient
import com.scttech.android.kotlin.gametimer.domain.device.TvClient
import com.scttech.android.kotlin.gametimer.domain.device.TvHealth
import com.scttech.android.kotlin.gametimer.domain.device.TvLocator
import com.scttech.android.kotlin.gametimer.domain.device.kasa.ConfiguredPlugClient
import com.scttech.android.kotlin.gametimer.domain.device.webos.SsdpTvDiscovery
import com.scttech.android.kotlin.gametimer.domain.device.webos.TvDiscovery
import com.scttech.android.kotlin.gametimer.domain.device.webos.TvSetup
import com.scttech.android.kotlin.gametimer.domain.device.webos.WebOsTvClient
import com.scttech.android.kotlin.gametimer.domain.session.EnforcementLoop
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeController
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeManager
import com.scttech.android.kotlin.gametimer.domain.session.WakeScheduler
import com.scttech.android.kotlin.gametimer.domain.settings.CredentialsStore
import com.scttech.android.kotlin.gametimer.domain.settings.SettingsStore
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairingStore
import com.scttech.android.kotlin.gametimer.domain.store.GameTimeStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

// A separate file so it can be left out of backups (see data_extraction_rules.xml).
private val Context.secretsDataStore: DataStore<Preferences> by preferencesDataStore(name = "secrets")

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): GameTimeDatabase =
        Room.databaseBuilder(context, GameTimeDatabase::class.java, "gametimer.db").build()

    @Provides
    @Singleton
    fun store(database: GameTimeDatabase): GameTimeStore = RoomGameTimeStore(database)

    @Provides
    @Singleton
    fun settingsStore(@ApplicationContext context: Context): SettingsStore =
        DataStoreSettingsStore(context.settingsDataStore)

    @Provides
    @Singleton
    fun credentialsStore(@ApplicationContext context: Context): CredentialsStore =
        DataStoreCredentialsStore(context.secretsDataStore, KeystoreSecretBox())

    @Provides
    @Singleton
    fun tvPairingStore(@ApplicationContext context: Context): TvPairingStore =
        DataStoreTvPairingStore(context.secretsDataStore, KeystoreSecretBox())

    @Provides
    @Singleton
    fun clock(): Clock = Clock.systemUTC()

    @Provides
    @Singleton
    fun webOsTv(settings: SettingsStore, pairings: TvPairingStore): WebOsTvClient =
        WebOsTvClient(settings, pairings)

    @Provides
    fun tvDiscovery(@ApplicationContext context: Context): TvDiscovery =
        MulticastTvDiscovery(context, SsdpTvDiscovery())

    @Provides
    fun tvSetup(tv: WebOsTvClient): TvSetup = tv

    @Provides
    fun tvClient(real: WebOsTvClient): TvClient = real

    @Provides
    @Singleton
    fun tvHealth(
        tv: TvClient,
        setup: TvSetup,
        discovery: TvDiscovery,
        settings: SettingsStore,
        pairings: TvPairingStore,
    ): TvHealth = TvHealth(tv, setup, TvLocator(discovery, settings, pairings))

    @Provides
    @Singleton
    fun plugClient(settings: SettingsStore, credentials: CredentialsStore): PlugClient =
        ConfiguredPlugClient(settings, credentials)

    @Provides
    @Singleton
    fun statusRelay(): SessionStatusRelay = SessionStatusRelay()

    @Provides
    @Singleton
    fun notifications(@ApplicationContext context: Context): SessionNotifications = SessionNotifications(context)

    @Provides
    @Singleton
    fun wakeScheduler(@ApplicationContext context: Context): WakeScheduler = AlarmWakeScheduler(context)

    @Provides
    @Singleton
    fun enforcementLoop(
        manager: GameTimeManager,
        enforcer: Enforcer,
        clock: Clock,
        scheduler: WakeScheduler,
        relay: SessionStatusRelay,
    ): EnforcementLoop = EnforcementLoop(manager, enforcer, clock, scheduler, onStatus = relay::publish)

    @Provides
    @Singleton
    fun backgroundLauncher(@ApplicationContext context: Context, manager: GameTimeManager): BackgroundLauncher =
        ServiceBackgroundLauncher(context, manager)

    @Provides
    fun readinessChecker(@ApplicationContext context: Context): ReadinessChecker = AndroidReadinessChecker(context)

    @Provides
    @Singleton
    fun enforcer(tv: TvClient, plug: PlugClient, settings: SettingsStore, clock: Clock): Enforcer =
        Enforcer(tv, plug, settings, clock)

    @Provides
    @Singleton
    fun manager(store: GameTimeStore, clock: Clock, settings: SettingsStore, enforcer: Enforcer): GameTimeManager =
        GameTimeManager(
            store = store,
            clock = clock,
            rules = { settings.current().rules },
            settings = { settings.current().session },
            listener = enforcer,
        )

    @Provides
    @Singleton
    fun controller(manager: GameTimeManager, enforcer: Enforcer): GameTimeController =
        GameTimeController(manager, enforcer)
}
