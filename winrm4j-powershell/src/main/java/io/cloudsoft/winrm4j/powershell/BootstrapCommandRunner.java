package io.cloudsoft.winrm4j.powershell;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

import io.cloudsoft.winrm4j.client.CommandSpec;
import io.cloudsoft.winrm4j.client.ReceiveChunk;
import io.cloudsoft.winrm4j.client.WinRmCommand;
import io.cloudsoft.winrm4j.client.WinRmShell;

/** Executes a bounded, finite setup command through the same WS-Man shell as the persistent bridge. */
final class BootstrapCommandRunner {

    private static final Duration COMMAND_TIMEOUT = Duration.ofMinutes(1);
    private static final int MAX_OUTPUT_BYTES = 64 * 1024;

    private BootstrapCommandRunner() {
    }

    static Result execute(WinRmShell shell, PowerShellExecutable executable, String script) {
        Objects.requireNonNull(shell, "shell");
        Objects.requireNonNull(executable, "executable");
        byte[] input = Objects.requireNonNull(script, "script").getBytes(UTF_8);
        WinRmCommand command = shell.start(new CommandSpec(executable.command(), List.of(
                "-NoLogo", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", "-"), true));
        try {
            command.send(input, true);
            ByteArrayOutputStream stdout = new ByteArrayOutputStream();
            ByteArrayOutputStream stderr = new ByteArrayOutputStream();
            long deadline = System.nanoTime() + COMMAND_TIMEOUT.toNanos();
            while (true) {
                if (System.nanoTime() - deadline >= 0) {
                    throw new BootstrapDeploymentException("bootstrap setup command timed out");
                }
                ReceiveChunk chunk = command.receive();
                append(stdout, chunk.stdout());
                append(stderr, chunk.stderr());
                if (chunk.isDone()) {
                    return new Result(stdout.toByteArray(), stderr.toByteArray(), chunk.exitCode());
                }
            }
        } finally {
            try {
                command.close();
            } catch (RuntimeException ignored) {
                // A completed one-shot command may already have been released by the server.
            }
        }
    }

    private static void append(ByteArrayOutputStream destination, List<byte[]> chunks) {
        for (byte[] chunk : chunks) {
            if (destination.size() > MAX_OUTPUT_BYTES - chunk.length) {
                throw new BootstrapDeploymentException("bootstrap setup command exceeded the output limit");
            }
            destination.writeBytes(chunk);
        }
    }

    record Result(byte[] stdout, byte[] stderr, Integer exitCode) {
        Result {
            stdout = stdout.clone();
            stderr = stderr.clone();
        }

        @Override
        public byte[] stdout() {
            return stdout.clone();
        }

        @Override
        public byte[] stderr() {
            return stderr.clone();
        }
    }
}
