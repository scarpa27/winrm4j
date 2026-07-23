package io.cloudsoft.winrm4j.client;

/**
 * A WS-Man Windows Shell resource that can start one or more commands.
 */
public interface WinRmShell extends AutoCloseable {

    String shellId();

    WinRmCommand start(CommandSpec spec);

    @Override
    void close();
}
