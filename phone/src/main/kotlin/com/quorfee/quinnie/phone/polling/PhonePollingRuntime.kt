package com.quorfee.quinnie.phone.polling

import android.content.Context
import com.quorfee.quinnie.phone.decisions.DecisionDispatcher
import com.quorfee.quinnie.phone.forge.DefaultPhoneForgeFactory
import com.quorfee.quinnie.phone.storage.PhoneStorage
import com.quorfee.quinnie.phone.sync.PhoneWatchSyncClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

data class PollRuntimeState(
    val isPolling: Boolean = false,
    val lastResult: ActiveProjectPollResult? = null,
    val lastError: String? = null,
)

/**
 * Process-scoped holder sharing [PhoneStorage], [ForgeProviderCache] (for ETag reuse),
 * [ActiveProjectPoller], [DecisionDispatcher], and live [PollRuntimeState] between foreground UI,
 * WorkManager background polls, and Wearable listener messages (T1.4.1, T1.4.2).
 */
class PhonePollingRuntime private constructor(
    appContext: Context,
) {
    val storage: PhoneStorage = PhoneStorage.create(appContext)
    val watchSyncClient: PhoneWatchSyncClient = PhoneWatchSyncClient.create(appContext)
    val providerCache: ForgeProviderCache = ForgeProviderCache(DefaultPhoneForgeFactory)

    private val seenStateStore = FilePollSeenStateStore(File(appContext.filesDir, SEEN_STATE_FILE_NAME))
    val notifier: AndroidPollDeltaNotifier = AndroidPollDeltaNotifier(appContext)

    val poller: ActiveProjectPoller = ActiveProjectPoller(
        configStore = storage.configStore,
        secretStore = storage.secretStore,
        providerCache = providerCache,
        seenStateStore = seenStateStore,
        watchStatePusher = WatchStatePusher { snapshot -> watchSyncClient.pushState(snapshot) },
        notifier = notifier,
    )

    private val pollMutex = Mutex()
    private val _state = MutableStateFlow(PollRuntimeState())
    val state: StateFlow<PollRuntimeState> = _state.asStateFlow()

    val decisionDispatcher: DecisionDispatcher = DecisionDispatcher(
        configStore = storage.configStore,
        secretStore = storage.secretStore,
        providerCache = providerCache,
        pendingDecisionsProvider = { _state.value.lastResult?.pendingDecisions.orEmpty() },
        onDispatched = { pollNow() },
        highCostNotifier = notifier,
    )

    suspend fun pollNow(): PollOutcome = pollMutex.withLock {
        _state.update { it.copy(isPolling = true, lastError = null) }
        val outcome = poller.pollActiveProject()
        when (outcome) {
            is PollOutcome.Success -> _state.update {
                it.copy(
                    isPolling = false,
                    lastResult = outcome.result,
                    lastError = null,
                )
            }
            PollOutcome.NoActiveProject -> _state.update {
                it.copy(
                    isPolling = false,
                    lastResult = null,
                    lastError = null,
                )
            }
            is PollOutcome.Failure -> _state.update {
                it.copy(
                    isPolling = false,
                    lastError = outcome.error.message ?: "Forge poll failed.",
                )
            }
        }
        outcome
    }

    companion object {
        private const val SEEN_STATE_FILE_NAME = "quinnie-poll-seen.json"

        @Volatile
        private var instance: PhonePollingRuntime? = null

        fun getInstance(context: Context): PhonePollingRuntime =
            instance ?: synchronized(this) {
                instance ?: PhonePollingRuntime(context.applicationContext).also { instance = it }
            }
    }
}
