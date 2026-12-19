package com.dost.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeStateTest {
    @Test fun oldCallDoesNotKeepDisconnectedAgentOnline() {
        val connected = DostUiState(hostname = "phone", clientCount = 1, lastAgentCallAtMs = 123)
        assertEquals(HeroState.CONNECTED, connected.heroState())
        assertEquals(HeroState.IDLE, connected.copy(clientCount = 0).heroState())
        assertEquals(HeroState.IDLE, connected.copy(clientCount = -1).heroState())
        assertEquals(HeroState.NOT_CONNECTED, connected.copy(hostname = "", clientCount = 0).heroState())
    }

    @Test fun activeAndStoppedStatesTakePrecedence() {
        val running = DostUiState(clientCount = 1, virtualRunning = true)
        assertEquals(HeroState.RUNNING, running.heroState())
        assertEquals(HeroState.PAUSED, running.copy(paused = true).heroState())
        assertEquals(HeroState.ESTOP, running.copy(paused = true, estopLocked = true).heroState())
    }
}
