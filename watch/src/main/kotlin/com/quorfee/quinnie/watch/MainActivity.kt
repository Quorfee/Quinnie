package com.quorfee.quinnie.watch

import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.Wearable
import com.quorfee.quinnie.shared.model.PendingDecision
import com.quorfee.quinnie.watch.sync.WatchSyncClient
import com.quorfee.quinnie.watch.ui.QuinnieWatchScreen
import com.quorfee.quinnie.watch.ui.WatchUiController
import com.quorfee.quinnie.watch.ui.theme.QuinnieWatchTheme
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Wear OS entry point wiring live Wearable Data Layer updates and speech-only voice capture
 * (ADR-002, ADR-009, R1, R3, R4).
 */
class MainActivity : ComponentActivity(), DataClient.OnDataChangedListener {

    private val scope = MainScope()
    private lateinit var dataClient: DataClient
    private lateinit var controller: WatchUiController
    private var voiceTargetDecision: PendingDecision? = null

    private val speechRecognizerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val decision = voiceTargetDecision
        voiceTargetDecision = null
        if (decision != null && result.resultCode == RESULT_OK) {
            val transcript = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                .orEmpty()
            controller.onVoiceTranscriptCaptured(decision, transcript)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dataClient = Wearable.getDataClient(applicationContext)
        controller = WatchUiController(WatchSyncClient.create(applicationContext))

        setContent {
            val state by controller.state.collectAsState()
            QuinnieWatchTheme {
                QuinnieWatchScreen(
                    state = state,
                    onSelectOption = { decision, option ->
                        scope.launch { controller.onSelectOption(decision, option) }
                    },
                    onLaunchVoiceReply = ::launchSpeechRecognizer,
                    onConfirmVoiceReply = {
                        scope.launch { controller.onConfirmVoiceReply() }
                    },
                    onCancelVoiceReply = controller::onCancelVoiceReply,
                    onRequestRefresh = {
                        scope.launch { controller.onRequestRefresh() }
                    },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dataClient.addListener(this)
        scope.launch { controller.loadInitialState() }
    }

    override fun onStop() {
        dataClient.removeListener(this)
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        dataEvents
            .filter { it.type == DataEvent.TYPE_CHANGED }
            .mapNotNull { WatchSyncClient.parseStateDataItem(it.dataItem) }
            .maxByOrNull { it.syncedAtEpochMillis }
            ?.let(controller::onSnapshotReceived)
    }

    private fun launchSpeechRecognizer(decision: PendingDecision) {
        if (!decision.allowVoice) return
        voiceTargetDecision = decision
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, decision.prompt)
        }
        runCatching { speechRecognizerLauncher.launch(intent) }
            .onFailure {
                voiceTargetDecision = null
                controller.onVoiceTranscriptCaptured(decision, "")
            }
    }
}
