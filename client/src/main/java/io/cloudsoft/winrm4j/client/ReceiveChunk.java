package io.cloudsoft.winrm4j.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Data and state returned by exactly one WS-Man Receive request.
 */
public record ReceiveChunk(
        List<byte[]> stdout,
        List<byte[]> stderr,
        RemoteCommandState state,
        Integer exitCode,
        boolean operationTimedOut) {

    public ReceiveChunk {
        stdout = copy(stdout);
        stderr = copy(stderr);
        state = Objects.requireNonNullElse(state, RemoteCommandState.UNKNOWN);
    }

    @Override
    public List<byte[]> stdout() {
        return copy(stdout);
    }

    @Override
    public List<byte[]> stderr() {
        return copy(stderr);
    }

    public boolean isDone() {
        return state == RemoteCommandState.DONE;
    }

    private static List<byte[]> copy(List<byte[]> streams) {
        if (streams == null || streams.isEmpty()) {
            return List.of();
        }
        List<byte[]> copy = new ArrayList<>(streams.size());
        for (byte[] stream : streams) {
            copy.add(Arrays.copyOf(Objects.requireNonNull(stream, "stream"), stream.length));
        }
        return List.copyOf(copy);
    }
}
