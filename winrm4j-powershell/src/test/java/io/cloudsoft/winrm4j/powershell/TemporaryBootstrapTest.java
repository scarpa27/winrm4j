package io.cloudsoft.winrm4j.powershell;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

import org.testng.annotations.Test;

import io.cloudsoft.winrm4j.client.CommandSpec;
import io.cloudsoft.winrm4j.client.ReceiveChunk;
import io.cloudsoft.winrm4j.client.ReceiveOptions;
import io.cloudsoft.winrm4j.client.RemoteCommandState;
import io.cloudsoft.winrm4j.client.WinRmCommand;
import io.cloudsoft.winrm4j.client.WinRmShell;
import io.cloudsoft.winrm4j.powershell.bridge.BridgeFrame;
import io.cloudsoft.winrm4j.powershell.bridge.FrameCodec;
import io.cloudsoft.winrm4j.powershell.bridge.FrameParser;

public class TemporaryBootstrapTest {

    private static final String TOKEN = "abcdefghijklmnopqrstuvwx";

    @Test
    public void uploadsVerifiedBridgeThroughStdinAndCleansItOnClose() {
        String remotePath = "C:\\Users\\winrm4j-test\\AppData\\Local\\Temp\\winrm4j-bridge\\bridge.ps1";
        FakeCommand upload = new FakeCommand(done(pathMarker(remotePath), 0));
        FakeCommand bridge = new FakeCommand(chunks(readyFrame(), 23));
        bridge.acknowledgeClose = true;
        FakeCommand cleanup = new FakeCommand(done("", 0));
        QueueShell shell = new QueueShell(upload, bridge, cleanup);

        PersistentPowerShellSession session = PersistentPowerShellSession.open(shell, TemporaryBootstrap.powerShell(), TOKEN);
        session.close();

        assertEquals(shell.specifications.size(), 3);
        assertEquals(shell.specifications.get(0), setupCommand("pwsh.exe"));
        assertTrue(upload.sent.get(0).endOfStream());
        String uploadScript = new String(upload.sent.get(0).data(), UTF_8);
        assertTrue(uploadScript.contains("SHA256"));
        assertTrue(uploadScript.contains("ReadAllBytes($temporaryPath)"));
        assertTrue(uploadScript.contains("Bundled bridge SHA-256 verification failed."));
        assertTrue(uploadScript.length() > 10_000);

        CommandSpec bridgeCommand = shell.specifications.get(1);
        assertEquals(bridgeCommand.command(), "pwsh.exe");
        assertTrue(bridgeCommand.arguments().contains(remotePath));

        assertEquals(shell.specifications.get(2), setupCommand("pwsh.exe"));
        assertTrue(cleanup.sent.get(0).endOfStream());
        String cleanupScript = new String(cleanup.sent.get(0).data(), UTF_8);
        assertTrue(cleanupScript.contains(Base64.getEncoder().encodeToString(remotePath.getBytes(UTF_8))));
        assertTrue(shell.closed);
    }

    @Test
    public void rejectsUploadOutputWithoutTheStrictPathMarker() {
        FakeCommand upload = new FakeCommand(done("C:\\unsafe\\bridge.ps1", 0));
        QueueShell shell = new QueueShell(upload);

        assertTrue(expectThrows(BootstrapDeploymentException.class,
                () -> PersistentPowerShellSession.open(shell, TemporaryBootstrap.windowsPowerShell(), TOKEN))
                .getMessage().contains("path marker"));
        assertTrue(shell.closed);
    }

    private static CommandSpec setupCommand(String executable) {
        return new CommandSpec(executable, List.of(
                "-NoLogo", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", "-"), true);
    }

    private static String pathMarker(String path) {
        return "WINRM4J_BOOTSTRAP_PATH=" + Base64.getEncoder().encodeToString(path.getBytes(UTF_8));
    }

    private static BridgeFrame readyFrame() {
        String json = "{\"type\":\"ready\",\"requestId\":\"00000000-0000-0000-0000-000000000000\","
                + "\"sessionToken\":\"" + TOKEN + "\",\"protocolVersion\":\"PWSHBRIDGE/1\","
                + "\"powerShellVersion\":\"7.6.4\"}";
        return new BridgeFrame(TOKEN, new UUID(0, 0), json.getBytes(UTF_8));
    }

    private static BridgeFrame closedFrame(UUID requestId) {
        return new BridgeFrame(TOKEN, requestId,
                ("{\"type\":\"closed\",\"requestId\":\"" + requestId + "\"}").getBytes(UTF_8));
    }

    private static List<ReceiveChunk> chunks(BridgeFrame frame, int firstChunkSize) {
        byte[] encoded = new FrameCodec().encode(frame);
        int split = Math.min(firstChunkSize, encoded.length);
        return List.of(
                new ReceiveChunk(List.of(Arrays.copyOfRange(encoded, 0, split)), List.of(), RemoteCommandState.RUNNING,
                        null, false),
                new ReceiveChunk(List.of(Arrays.copyOfRange(encoded, split, encoded.length)), List.of(),
                        RemoteCommandState.RUNNING, null, false));
    }

    private static ReceiveChunk done(String stdout, int exitCode) {
        return new ReceiveChunk(List.of(stdout.getBytes(UTF_8)), List.of(), RemoteCommandState.DONE, exitCode, false);
    }

    private static final class QueueShell implements WinRmShell {
        private final Deque<FakeCommand> commands = new ArrayDeque<>();
        private final List<CommandSpec> specifications = new ArrayList<>();
        private boolean closed;

        private QueueShell(FakeCommand... commands) {
            this.commands.addAll(List.of(commands));
        }

        @Override
        public String shellId() {
            return "shell-1";
        }

        @Override
        public WinRmCommand start(CommandSpec spec) {
            specifications.add(spec);
            if (commands.isEmpty()) {
                throw new AssertionError("unexpected command start: " + spec);
            }
            return commands.removeFirst();
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static final class FakeCommand implements WinRmCommand {
        private final Deque<ReceiveChunk> receives = new ArrayDeque<>();
        private final List<Sent> sent = new ArrayList<>();
        private boolean acknowledgeClose;

        private FakeCommand(ReceiveChunk... receives) {
            this.receives.addAll(List.of(receives));
        }

        private FakeCommand(List<ReceiveChunk> receives) {
            this.receives.addAll(receives);
        }

        @Override
        public String commandId() {
            return "command-1";
        }

        @Override
        public void send(byte[] data, boolean endOfStream) {
            Sent item = new Sent(Arrays.copyOf(data, data.length), endOfStream);
            sent.add(item);
            if (acknowledgeClose && !endOfStream && new String(item.data(), UTF_8).contains("\"type\":\"close\"")) {
                BridgeFrame close = new FrameParser(TOKEN).accept(item.data()).get(0);
                receives.addAll(chunks(closedFrame(close.requestId()), 17));
            }
        }

        @Override
        public ReceiveChunk receive(ReceiveOptions options) {
            if (receives.isEmpty()) {
                throw new AssertionError("unexpected receive");
            }
            return receives.removeFirst();
        }

        @Override
        public RemoteCommandState status() {
            return RemoteCommandState.RUNNING;
        }

        @Override
        public void terminate() {
            // Nothing to release in the fake transport.
        }

        @Override
        public void close() {
            // Nothing to release in the fake transport.
        }
    }

    private record Sent(byte[] data, boolean endOfStream) {
        private Sent {
            data = Arrays.copyOf(data, data.length);
        }

        @Override
        public byte[] data() {
            return Arrays.copyOf(data, data.length);
        }
    }
}
