package io.cloudsoft.winrm4j.client;

/**
 * State reported by the WS-Man Windows Shell protocol for a command.
 */
public enum RemoteCommandState {
    PENDING,
    RUNNING,
    DONE,
    UNKNOWN
}
