package com.robertochavez.timetracker.core.sync

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** A destination change cannot race a transfer or its receipt application. */
@Singleton
class HubDeliverySession @Inject constructor(private val repository: HubSyncRepository) {
    private val mutex = Mutex()

    suspend fun <T> run(action: suspend () -> T): T = mutex.withLock { action() }

    suspend fun reconfigure(saveConnection: () -> Unit) = mutex.withLock {
        // Queue durably BEFORE changing credentials/address. Process death at
        // any point leaves records pending at the old or the new destination.
        repository.fullResync()
        saveConnection()
    }
}
