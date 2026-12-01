package dev.ayuislands.studio

import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.persistence.StoreDataException
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Path

internal sealed interface StudioApplicationState {
    data object Loading : StudioApplicationState

    data class Ready(
        val document: StudioDocument,
    ) : StudioApplicationState

    data class Unavailable(
        val reason: StudioBootstrapResult,
    ) : StudioApplicationState

    data object Closed : StudioApplicationState
}

/** Holds the store lock for the application lifetime and exposes readiness after durable acceptance. */
internal class StudioApplication(
    private val openStore: () -> StudioAppearanceStore,
    private val optionsDirectory: Path,
    private val userHome: String,
    private val ioDispatcher: CoroutineDispatcher,
    private val transactionId: () -> String,
) {
    private val lifecycle = Mutex()
    private var store: StudioAppearanceStore? = null
    private var state: StudioApplicationState = StudioApplicationState.Loading

    suspend fun start(): StudioApplicationState = open(retry = false)

    suspend fun retry(): StudioApplicationState = open(retry = true)

    suspend fun close() {
        withContext(NonCancellable) {
            lifecycle.withLock {
                if (state == StudioApplicationState.Closed) return@withLock
                state = StudioApplicationState.Closed
                withContext(ioDispatcher) { releaseStore() }
            }
        }
    }

    private suspend fun open(retry: Boolean): StudioApplicationState =
        lifecycle.withLock {
            when (val previous = state) {
                StudioApplicationState.Loading -> loadAndPublish()
                is StudioApplicationState.Unavailable -> if (retry) loadAndPublish() else previous
                is StudioApplicationState.Ready, StudioApplicationState.Closed -> previous
            }
        }

    private suspend fun loadAndPublish(): StudioApplicationState {
        state = StudioApplicationState.Loading
        val result = withContext(ioDispatcher) { loadStore() }
        val next =
            when (result) {
                is StudioBootstrapResult.Ready -> StudioApplicationState.Ready(result.document)
                else -> StudioApplicationState.Unavailable(result)
            }
        state = next
        return next
    }

    private fun loadStore(): StudioBootstrapResult {
        val owner =
            try {
                store ?: openStore().also { store = it }
            } catch (failure: IOException) {
                val issue = (failure as? StoreDataException)?.issue ?: StoreIssue.IO
                return StudioBootstrapResult.ReadOnly(StoreLoad.ReadOnly(issue))
            }
        val result = StudioBootstrap(owner, optionsDirectory, userHome).load(transactionId())
        if (result is StudioBootstrapResult.ReadOnly && result.state.issue == StoreIssue.LOCKED) releaseStore()
        return result
    }

    private fun releaseStore() {
        val owner = store
        store = null
        owner?.close()
    }
}
