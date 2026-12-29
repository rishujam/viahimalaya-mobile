package com.via.himalaya.di

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.via.himalaya.data.local.DatabaseFactory
import com.via.himalaya.data.local.NavigatorDatabase
import com.via.himalaya.data.local.NavigatorDatabaseFactory
import com.via.himalaya.data.local.TrekDatabase
import com.via.himalaya.data.local.UserPreferences
import com.via.himalaya.data.local.UserPreferencesImpl
import com.via.himalaya.data.remote.HttpClientFactory
import com.via.himalaya.data.repository.FirebaseAuthRepository
import com.via.himalaya.data.repository.AppConfigRepositoryImpl
import com.via.himalaya.data.repository.CustomPoiRepositoryImpl
import com.via.himalaya.data.repository.FeedbackRepositoryImpl
import com.via.himalaya.data.repository.TrekPlanRepositoryImpl
import com.via.himalaya.domain.repo.AppConfigRepository
import com.via.himalaya.domain.repo.CustomPoiRepository
import com.via.himalaya.domain.repo.FeedbackRepository
import com.via.himalaya.domain.repo.TrekPlanRepository
import com.via.himalaya.presentation.trekPlan.TrekPlanViewModel
import com.via.himalaya.data.repository.TrekRepositoryImpl
import com.via.himalaya.data.repository.RecordedTrailRepository
import com.via.himalaya.domain.DownloadGate
import com.via.himalaya.domain.TrekDownloader
import com.via.himalaya.domain.HikeRecorder
import com.via.himalaya.domain.RecorderLog
import com.via.himalaya.domain.RecordingJournal
import com.via.himalaya.presentation.recorder.TrailRecorderViewModel
import com.via.himalaya.presentation.recorder.RecordedTrailsViewModel
import com.via.himalaya.domain.Tracker
import com.via.himalaya.domain.repo.AuthRepository
import com.via.himalaya.domain.repo.TrekRepository
import com.via.himalaya.data.remote.FirebaseTracker
import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.auth.FirebaseAuth
import dev.gitlive.firebase.auth.auth
import org.koin.core.module.Module
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.bind
import org.koin.dsl.module
import com.via.himalaya.presentation.addPoi.AddPoiViewModel
import com.via.himalaya.presentation.auth.AuthViewModel
import com.via.himalaya.presentation.explore.ExploreViewModel
import com.via.himalaya.presentation.trekDetail.TrekDetailViewModel
import com.via.himalaya.presentation.downloads.DownloadedTrekViewModel
import dev.gitlive.firebase.analytics.FirebaseAnalytics
import dev.gitlive.firebase.analytics.analytics

expect val platformModule: Module

val sharedModule = module {
    single { HttpClientFactory.create(get()) }
    single<FirebaseAuth> { Firebase.auth }

    single {
        get<DatabaseFactory>()
            .create()
            .addMigrations(
                TrekDatabase.MIGRATION_1_2,
                TrekDatabase.MIGRATION_2_3,
                TrekDatabase.MIGRATION_3_4,
                TrekDatabase.MIGRATION_4_5,
                TrekDatabase.MIGRATION_5_6
            )
            .setDriver(BundledSQLiteDriver())
            .build()
    }

    single { get<TrekDatabase>().trekDao }
    single { get<TrekDatabase>().trekPlanDao }
    single { get<TrekDatabase>().customPoiDao }

    single {
        get<NavigatorDatabaseFactory>()
            .create()
            .addMigrations(NavigatorDatabase.MIGRATION_1_2)
            .setDriver(BundledSQLiteDriver())
            .build()
    }
    single { get<NavigatorDatabase>().navigatorDao }
    single { get<NavigatorDatabase>().recordedTrailDao }
    single<FirebaseAnalytics> { Firebase.analytics }
    singleOf(::FirebaseTracker).bind<Tracker>()

    single<UserPreferences> { UserPreferencesImpl(get()) }

    singleOf(::DownloadGate)
    singleOf(::TrekDownloader)
    singleOf(::RecorderLog).bind<RecordingJournal>()
    singleOf(::HikeRecorder)
    singleOf(::TrekRepositoryImpl).bind<TrekRepository>()
    singleOf(::RecordedTrailRepository)
    singleOf(::TrekPlanRepositoryImpl).bind<TrekPlanRepository>()
    singleOf(::AppConfigRepositoryImpl).bind<AppConfigRepository>()
    singleOf(::FeedbackRepositoryImpl).bind<FeedbackRepository>()
    singleOf(::CustomPoiRepositoryImpl).bind<CustomPoiRepository>()
    viewModelOf(::ExploreViewModel)
    viewModelOf(::TrekDetailViewModel)
    viewModelOf(::AddPoiViewModel)
    viewModelOf(::TrekPlanViewModel)
    singleOf(::FirebaseAuthRepository).bind<AuthRepository>()
    viewModelOf(::AuthViewModel)
    viewModelOf(::DownloadedTrekViewModel)
    viewModelOf(::TrailRecorderViewModel)
    viewModelOf(::RecordedTrailsViewModel)
}
