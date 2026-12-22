package com.saksham.cailin.ui.orb

enum class OrbState(val label: String) {
    STANDBY("idle"),
    LISTENING("listening"),
    THINKING("thinking"),
    SPEAKING("speaking"),
    OFFLINE("offline")
}
