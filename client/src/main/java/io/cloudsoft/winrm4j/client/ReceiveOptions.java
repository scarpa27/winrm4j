package io.cloudsoft.winrm4j.client;

/**
 * Options for one WS-Man Receive request.
 */
public record ReceiveOptions(String desiredStreams, boolean keepAlive) {

    public ReceiveOptions {
        if (desiredStreams == null || desiredStreams.isBlank()) {
            throw new IllegalArgumentException("desiredStreams must not be blank");
        }
    }

    public ReceiveOptions() {
        this("stdout stderr", true);
    }

    public static ReceiveOptions defaults() {
        return new ReceiveOptions();
    }
}
