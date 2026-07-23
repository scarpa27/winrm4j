package io.cloudsoft.winrm4j.client;

/**
 * A command running in a {@link WinRmShell}.
 */
public interface WinRmCommand extends AutoCloseable {

    String commandId();

    void send(byte[] data, boolean endOfStream);

    ReceiveChunk receive(ReceiveOptions options);

    default ReceiveChunk receive() {
        return receive(ReceiveOptions.defaults());
    }

    RemoteCommandState status();

    void terminate();

    @Override
    void close();
}
