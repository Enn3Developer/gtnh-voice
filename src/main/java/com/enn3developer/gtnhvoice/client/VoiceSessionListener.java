package com.enn3developer.gtnhvoice.client;

/** Internal observer of client voice session start/stop transitions. */
interface VoiceSessionListener {

    default void sessionStarted() {}

    default void sessionStopping() {}
}
