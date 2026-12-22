package com.turbospork.agent.service.agent

import com.turbospork.agent.data.api.AgentAction
import com.turbospork.agent.data.api.ProviderHealthSnapshot
import com.turbospork.agent.service.voice.BtAudioDiagnostics

enum class AgentStatus(val label: String) {
    IDLE("Idle"),
    LISTENING("Listening"),
    THINKING("Thinking"),
    ACTING("Acting"),
    SPEAKING("Speaking"),
    INTERRUPTED("Interrupted"),
    AWAITING_CONFIRMATION("Confirm Action"),
    RATE_LIMITED("Rate Limited"),
    PAUSED("Paused"),
    ERROR("Error")
}

data class PendingConfirmation(
    val action: AgentAction,
    val targetLabel: String,
    val matchedKeyword: String,
    val summary: String
)

data class CommandLogEntry(
    val id: Long,
    val timestampMs: Long,
    val title: String,
    val detail: String,
    val status: AgentStatus
)

data class AgentUiState(
    val status: AgentStatus = AgentStatus.IDLE,
    val micState: MicState = MicState.PAUSED,
    val isServiceRunning: Boolean = false,
    val isPaused: Boolean = false,
    val isListening: Boolean = false,
    val continuousListenMode: Boolean = true,
    val dryRunPreviewEnabled: Boolean = true,
    val lastTranscript: String = "",
    val partialTranscript: String = "",
    val currentThought: String = "",
    val activeTaskGoal: String = "",
    val activeSubgoals: List<String> = emptyList(),
    val taskPillText: String = "",
    val stagnationCount: Int = 0,
    val currentStep: Int = 0,
    val maxSteps: Int = 12,
    val lastStepLatencyMs: Long = 0L,
    val sessionTokensUsed: Int = 0,
    val sessionCachedTokens: Int = 0,
    val sessionCallsSaved: Int = 0,
    val persistedSessionsCount: Int = 0,
    val recentSessions: List<PersistedSessionRecord> = emptyList(),
    val captureModeLabel: String = "UI-Tree + Voice",
    val captureBlockedBanner: String? = null,
    val lastError: String? = null,
    val activeRouteLabel: String = "No API key configured",
    val providerHealthList: List<ProviderHealthSnapshot> = emptyList(),
    val btDiagnostics: BtAudioDiagnostics = BtAudioDiagnostics(),
    val rateLimitCountdownSec: Long = 0L,
    val pendingConfirmation: PendingConfirmation? = null,
    val logs: List<CommandLogEntry> = emptyList()
)
