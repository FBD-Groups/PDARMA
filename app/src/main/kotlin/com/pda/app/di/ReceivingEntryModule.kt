package com.pda.app.di

import com.pda.app.data.prefs.DataStorePendingBatchStore
import com.pda.app.data.prefs.PendingBatchStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ReceivingEntryModule {
    @Binds
    @Singleton
    abstract fun bindPendingBatchStore(impl: DataStorePendingBatchStore): PendingBatchStore
}
