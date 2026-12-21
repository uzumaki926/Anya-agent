package com.turbospork.agent.service.agent

import com.turbospork.agent.data.api.AgentAction

enum class AgentStatus(val label: String) {
    IDLE("Idle"),
    LISTENING("Listening"),
    THINKING("Thinking"),
    ACTING("Acting"),
    SPEAKING("Speaking"),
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
    val isServiceRunning: Boolean = false,
    val isPaused: Boolean = false,
    val isListening: Boolean = false,
    val lastTranscript: String = "",
    val partialTranscript: String = "",
    val currentThought: String = "",
    val currentStep: Int = 0,
    val maxSteps: Int = 12,
    val lastError: String? = null,
    val rateLimitCountdownSec: Long = 0L,
    val pendingConfirmation: PendingConfirmation? = null,
    val logs: List<CommandLogEntry> = emptyList()
)
