package io.cloudsoft.winrm4j.powershell;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import io.cloudsoft.winrm4j.client.ReceiveChunk;
import io.cloudsoft.winrm4j.client.WinRmClient;
import io.cloudsoft.winrm4j.client.WinRmCommand;
import io.cloudsoft.winrm4j.client.WinRmShell;
import io.cloudsoft.winrm4j.powershell.bridge.BridgeFrame;
import io.cloudsoft.winrm4j.powershell.bridge.BridgeJsonCodec;
import io.cloudsoft.winrm4j.powershell.bridge.BridgeReady;
import io.cloudsoft.winrm4j.powershell.bridge.FrameCodec;
import io.cloudsoft.winrm4j.powershell.bridge.FrameParser;

/**
 * A serial, stateful PowerShell session backed by one WinRM shell command and one persistent runspace.
 *
 * <p>The caller owns the supplied {@link WinRmClient}; closing this object closes only the shell and
 * command created for the session.</p>
 */
public final class PersistentPowerShellSession implements AutoCloseable {

    private static final Duration BOOTSTRAP_TIMEOUT = Duration.ofMinutes(1);
    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(10);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Object lock = new Object();
    private final WinRmShell shell;
    private final String sessionToken;
    private final TemporaryBootstrapLease temporaryBootstrap;
    private final FrameCodec frameCodec = new FrameCodec();
    private final FrameParser frameParser;
    private final BridgeJsonCodec jsonCodec = new BridgeJsonCodec();

    private WinRmCommand command;
    private PowerShellSessionState state = PowerShellSessionState.NEW;
    private String powerShellVersion;

    private PersistentPowerShellSession(WinRmShell shell, String sessionToken) {
        this(shell, sessionToken, null);
    }

    private PersistentPowerShellSession(WinRmShell shell, String sessionToken, TemporaryBootstrapLease temporaryBootstrap) {
        this.shell = Objects.requireNonNull(shell, "shell");
        this.sessionToken = Objects.requireNonNull(sessionToken, "sessionToken");
        this.temporaryBootstrap = temporaryBootstrap;
        this.frameParser = new FrameParser(sessionToken);
    }

    /**
     * Creates a shell through the client and starts a predeployed bridge script in it.
     */
    public static PersistentPowerShellSession open(WinRmClient client, BootstrapDescriptor bootstrap) {
        return open(Objects.requireNonNull(client, "client").createShell(), bootstrap);
    }

    /**
     * Explicitly uploads the bundled bridge to a temporary remote path, verifies it, and starts it.
     */
    public static PersistentPowerShellSession open(WinRmClient client, TemporaryBootstrap bootstrap) {
        return open(Objects.requireNonNull(client, "client").createShell(), bootstrap);
    }

    /**
     * Starts a predeployed bridge script in a caller-supplied shell. The returned session owns that shell.
     */
    public static PersistentPowerShellSession open(WinRmShell shell, BootstrapDescriptor bootstrap) {
        return open(shell, bootstrap, newSessionToken());
    }

    /**
     * Explicitly uploads the bundled bridge through the supplied shell before starting the persistent command.
     * The returned session owns the shell and removes the uploaded bridge during best-effort cleanup.
     */
    public static PersistentPowerShellSession open(WinRmShell shell, TemporaryBootstrap bootstrap) {
        return open(shell, bootstrap, newSessionToken());
    }

    static PersistentPowerShellSession open(WinRmShell shell, TemporaryBootstrap bootstrap, String sessionToken) {
        WinRmShell source = Objects.requireNonNull(shell, "shell");
        try {
            TemporaryBootstrapLease lease = TemporaryBootstrapUploader.upload(source,
                    Objects.requireNonNull(bootstrap, "bootstrap"));
            return open(source, lease.descriptor(), sessionToken, lease);
        } catch (RuntimeException e) {
            try {
                source.close();
            } catch (RuntimeException ignored) {
                // The deployment command may already have caused the server to delete its shell.
            }
            throw e;
        }
    }

    static PersistentPowerShellSession open(WinRmShell shell, BootstrapDescriptor bootstrap, String sessionToken) {
        return open(shell, bootstrap, sessionToken, null);
    }

    private static PersistentPowerShellSession open(WinRmShell shell, BootstrapDescriptor bootstrap, String sessionToken,
            TemporaryBootstrapLease temporaryBootstrap) {
        PersistentPowerShellSession session = new PersistentPowerShellSession(shell, sessionToken, temporaryBootstrap);
        session.bootstrap(Objects.requireNonNull(bootstrap, "bootstrap"));
        return session;
    }

    /**
     * Executes one script in the persistent runspace. Calls are deliberately serialized.
     *
     * <p>If the configured request timeout elapses, this session is closed and must be replaced. There
     * is no safe way to reuse a runspace whose in-flight pipeline might still be executing.</p>
     */
    public PowerShellResult execute(PowerShellRequest request) {
        PowerShellRequest source = Objects.requireNonNull(request, "request");
        synchronized (lock) {
            requireState(PowerShellSessionState.READY);
            state = PowerShellSessionState.EXECUTING;
            try {
                command.send(frameCodec.encode(jsonCodec.encodeRequest(sessionToken, source)), false);
                PowerShellResult result = jsonCodec.decodeResult(awaitFrame(source.requestId(), source.timeout()));
                if (result.sessionHealth() != SessionHealth.READY) {
                    breakSession();
                } else {
                    state = PowerShellSessionState.READY;
                }
                return result;
            } catch (RuntimeException e) {
                breakSession();
                throw e;
            }
        }
    }

    /**
     * Current local lifecycle state. A {@link PowerShellSessionState#BROKEN} session cannot be reused.
     */
    public PowerShellSessionState state() {
        synchronized (lock) {
            return state;
        }
    }

    /**
     * Version reported by the remote bridge after its readiness handshake.
     */
    public String powerShellVersion() {
        synchronized (lock) {
            if (powerShellVersion == null) {
                throw new IllegalStateException("PowerShell bridge has not completed its readiness handshake");
            }
            return powerShellVersion;
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (state == PowerShellSessionState.CLOSED) {
                return;
            }
            state = PowerShellSessionState.CLOSING;
            if (command != null) {
                try {
                    UUID closeRequestId = UUID.randomUUID();
                    command.send(frameCodec.encode(jsonCodec.encodeClose(sessionToken, closeRequestId)), false);
                    jsonCodec.decodeClosed(awaitFrame(closeRequestId, CLOSE_TIMEOUT));
                } catch (RuntimeException ignored) {
                    // The bridge may have already failed; end stdin and release WS-Man resources below.
                }
                try {
                    command.send(new byte[0], true);
                } catch (RuntimeException ignored) {
                    // Closing is best effort: a failed or already-completed command is still released below.
                }
            }
            releaseResources();
            state = PowerShellSessionState.CLOSED;
        }
    }

    private void bootstrap(BootstrapDescriptor bootstrap) {
        synchronized (lock) {
            state = PowerShellSessionState.BOOTSTRAPPING;
            try {
                command = shell.start(bootstrap.command(sessionToken));
                BridgeReady ready = jsonCodec.decodeReady(awaitFrame(new UUID(0, 0), BOOTSTRAP_TIMEOUT));
                powerShellVersion = ready.powerShellVersion();
                state = PowerShellSessionState.READY;
            } catch (RuntimeException e) {
                breakSession();
                throw e;
            }
        }
    }

    private BridgeFrame awaitFrame(UUID expectedRequestId, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            if (System.nanoTime() - deadline >= 0) {
                throw new PowerShellSessionLostException("timed out waiting for persistent PowerShell bridge response");
            }
            ReceiveChunk chunk = command.receive();
            rejectStandardError(chunk);
            List<BridgeFrame> frames = acceptStandardOutput(chunk);
            if (frames.size() > 1) {
                throw new PowerShellProtocolException("bridge returned multiple responses for one request");
            }
            if (!frames.isEmpty()) {
                BridgeFrame frame = frames.get(0);
                if (!expectedRequestId.equals(frame.requestId())) {
                    throw new PowerShellProtocolException("bridge returned an unexpected request ID");
                }
                return frame;
            }
            if (chunk.isDone()) {
                frameParser.finish();
                throw new PowerShellSessionLostException("persistent PowerShell bridge command ended before responding");
            }
        }
    }

    private List<BridgeFrame> acceptStandardOutput(ReceiveChunk chunk) {
        java.util.ArrayList<BridgeFrame> frames = new java.util.ArrayList<>();
        for (byte[] bytes : chunk.stdout()) {
            frames.addAll(frameParser.accept(bytes));
        }
        return List.copyOf(frames);
    }

    private static void rejectStandardError(ReceiveChunk chunk) {
        for (byte[] bytes : chunk.stderr()) {
            if (bytes.length > 0) {
                throw new PowerShellSessionLostException("persistent PowerShell bridge wrote to standard error");
            }
        }
    }

    private void requireState(PowerShellSessionState expected) {
        if (state != expected) {
            throw new IllegalStateException("persistent PowerShell session is " + state + ", not " + expected);
        }
    }

    private void breakSession() {
        if (state == PowerShellSessionState.CLOSED || state == PowerShellSessionState.BROKEN) {
            return;
        }
        state = PowerShellSessionState.BROKEN;
        releaseResources();
    }

    private void releaseResources() {
        if (command != null) {
            try {
                command.close();
            } catch (RuntimeException ignored) {
                // Releasing the shell remains useful even if the command is already absent remotely.
            } finally {
                command = null;
            }
        }
        if (temporaryBootstrap != null) {
            try {
                temporaryBootstrap.cleanup(shell);
            } catch (RuntimeException ignored) {
                // Cleanup is best effort. A disconnected server can leave a stale random temporary bridge file.
            }
        }
        try {
            shell.close();
        } catch (RuntimeException ignored) {
            // The command may already have caused the server to delete its shell.
        }
    }

    private static String newSessionToken() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
