package com.panandafog.karting

// Only DebugApplication connects a sink, and only while diagnostics are enabled.
// Pass counters and fixed decision labels, never speech text, identities or network payloads.
internal interface EngineerLogSink {
    fun event(message: String)
    fun audio(message: String)
    fun packet(received: Long, phase: BoxPhase?, rows: Int, disconnected: Boolean)
    fun tick()
    fun resetMonitor()
    fun decision(key: String, message: String)
}

internal object EngineerLog {
    @Volatile var sink: EngineerLogSink? = null
}

internal inline fun engineerEvent(event: () -> String) {
    if (BuildConfig.DEBUG) EngineerLog.sink?.event(event())
}

internal inline fun engineerAudio(event: () -> String) {
    if (BuildConfig.DEBUG) EngineerLog.sink?.audio(event())
}

internal inline fun engineerDecision(key: String, event: () -> String) {
    if (BuildConfig.DEBUG) EngineerLog.sink?.decision(key, event())
}

internal fun engineerPacket(board: Board) {
    if (BuildConfig.DEBUG) EngineerLog.sink?.packet(board.received, board.state, board.rows.size, board.disconnected)
}
