package com.frostactive.aura.data.di

import android.content.Context
import com.frostactive.aura.core.ApplicationScope
import com.frostactive.aura.core.IoDispatcher
import com.frostactive.aura.data.firebase.FirestorePaths
import com.frostactive.aura.data.local.db.FrostDatabase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton @ApplicationScope
    fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides @IoDispatcher
    fun io(): CoroutineDispatcher = Dispatchers.IO

    @Provides @Singleton fun auth(): FirebaseAuth = FirebaseAuth.getInstance()
    @Provides @Singleton fun firestore(): FirebaseFirestore = FirebaseFirestore.getInstance()
    // Same region as the web app (src/firebase.ts)
    @Provides @Singleton fun functions(): FirebaseFunctions = FirebaseFunctions.getInstance("us-central1")
    @Provides @Singleton fun paths(db: FirebaseFirestore) = FirestorePaths(db)

    @Provides @Singleton
    fun database(@ApplicationContext ctx: Context): FrostDatabase = FrostDatabase.build(ctx)
    @Provides fun statsDao(db: FrostDatabase) = db.dayStatsDao()
}
