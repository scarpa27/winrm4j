package io.cloudsoft.winrm4j.powershell;

/**
 * Lifecycle of one stateful PowerShell bridge session.
 */
public enum PowerShellSessionState {
    NEW,
    BOOTSTRAPPING,
    READY,
    EXECUTING,
    CLOSING,
    CLOSED,
    BROKEN
}
