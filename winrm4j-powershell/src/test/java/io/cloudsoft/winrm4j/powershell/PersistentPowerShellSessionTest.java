package io.cloudsoft.winrm4j.powershell;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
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

public class PersistentPowerShellSessionTest {

    private static final String TOKEN = "abcdefghijklmnopqrstuvwx";

    @Test
    public void executesOneFramedRequestInTheReadyBridgeCommand() {
        UUID requestId = UUID.randomUUID();
        FakeCommand command = new FakeCommand(chunks(readyFrame(), 11));
        command.acknowledgeClose = true;
        command.receives.addAll(chunks(resultFrame(requestId), 17));
        FakeShell shell = new FakeShell(command);

        PersistentPowerShellSession session = PersistentPowerShellSession.open(shell,
                BootstrapDescriptor.powerShell("C:\\ProgramData\\WinRM4J\\bridge.ps1"), TOKEN);
        PowerShellResult result = session.execute(new PowerShellRequest(requestId, "Set-Location C:\\temp",
                Duration.ofSeconds(5), CaptureOptions.defaults(), false));

        assertEquals(session.state(), PowerShellSessionState.READY);
        assertEquals(session.powerShellVersion(), "7.6.4");
        assertTrue(result.isSuccessful());
        assertEquals(result.output().get(0).display(), "C:\\temp");
        assertEquals(shell.started.command(), "pwsh.exe");
        assertFalse(command.sent.get(0).endOfStream());
        BridgeFrame requestFrame = new FrameParser(TOKEN).accept(command.sent.get(0).data()).get(0);
        assertEquals(requestFrame.requestId(), requestId);

        session.close();
        BridgeFrame closeFrame = new FrameParser(TOKEN).accept(command.sent.get(1).data()).get(0);
        assertFalse(command.sent.get(1).endOfStream());
        assertTrue(new String(closeFrame.payload(), UTF_8).contains("\"type\":\"close\""));
        assertTrue(command.sent.get(2).endOfStream());
        assertEquals(session.state(), PowerShellSessionState.CLOSED);
        assertTrue(command.closed);
        assertTrue(shell.closed);
    }

    @Test
    public void marksTheSessionBrokenWhenTheBridgeEndsBeforeAResult() {
        FakeCommand command = new FakeCommand(chunks(readyFrame(), 31));
        command.receives.add(new ReceiveChunk(List.of(), List.of(), RemoteCommandState.DONE, 1, false));
        FakeShell shell = new FakeShell(command);
        PersistentPowerShellSession session = PersistentPowerShellSession.open(shell,
                BootstrapDescriptor.windowsPowerShell("C:\\bridge.ps1"), TOKEN);

        assertTrue(expectThrows(PowerShellSessionLostException.class,
                () -> session.execute(PowerShellRequest.script("'never returned'"))).getMessage().contains("ended"));
        assertEquals(session.state(), PowerShellSessionState.BROKEN);
        assertTrue(command.closed);
        assertTrue(shell.closed);
    }

    @Test
    public void marksTheSessionBrokenAfterTheBridgeStopsATimedOutPipeline() {
        UUID requestId = UUID.randomUUID();
        FakeCommand command = new FakeCommand(chunks(readyFrame(), 31));
        command.receives.addAll(chunks(timedOutResultFrame(requestId), 41));
        FakeShell shell = new FakeShell(command);
        PersistentPowerShellSession session = PersistentPowerShellSession.open(shell,
                BootstrapDescriptor.powerShell("C:\\bridge.ps1"), TOKEN);

        PowerShellResult result = session.execute(new PowerShellRequest(requestId, "Start-Sleep -Seconds 10",
                Duration.ofMillis(100), CaptureOptions.defaults(), false));

        assertEquals(result.state(), PipelineState.STOPPED);
        assertTrue(result.hadErrors());
        assertEquals(result.sessionHealth(), SessionHealth.BROKEN);
        assertEquals(session.state(), PowerShellSessionState.BROKEN);
        assertTrue(command.closed);
        assertTrue(shell.closed);
    }

    private static BridgeFrame readyFrame() {
        String json = "{\"type\":\"ready\",\"requestId\":\"00000000-0000-0000-0000-000000000000\","
                + "\"sessionToken\":\"" + TOKEN + "\",\"protocolVersion\":\"PWSHBRIDGE/1\","
                + "\"powerShellVersion\":\"7.6.4\"}";
        return new BridgeFrame(TOKEN, new UUID(0, 0), json.getBytes(UTF_8));
    }

    private static BridgeFrame resultFrame(UUID requestId) {
        String json = ("{\"type\":\"result\",\"requestId\":\"%s\",\"pipelineState\":\"Completed\","
                + "\"hadErrors\":false,\"output\":[{\"kind\":\"string\",\"typeNames\":[\"System.String\"],"
                + "\"display\":\"C:\\\\temp\"}],\"durationMs\":1,\"sessionHealth\":\"READY\"}")
                .formatted(requestId);
        return new BridgeFrame(TOKEN, requestId, json.getBytes(UTF_8));
    }

    private static BridgeFrame timedOutResultFrame(UUID requestId) {
        String json = ("{\"type\":\"result\",\"requestId\":\"%s\",\"pipelineState\":\"Stopped\","
                + "\"hadErrors\":true,\"durationMs\":100,\"sessionHealth\":\"BROKEN\"}")
                .formatted(requestId);
        return new BridgeFrame(TOKEN, requestId, json.getBytes(UTF_8));
    }

    private static BridgeFrame closedFrame(UUID requestId) {
        String json = "{\"type\":\"closed\",\"requestId\":\"" + requestId + "\"}";
        return new BridgeFrame(TOKEN, requestId, json.getBytes(UTF_8));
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

    private static final class FakeShell implements WinRmShell {
        private final FakeCommand command;
        private CommandSpec started;
        private boolean closed;

        private FakeShell(FakeCommand command) {
            this.command = command;
        }

        @Override
        public String shellId() {
            return "shell-1";
        }

        @Override
        public WinRmCommand start(CommandSpec spec) {
            started = spec;
            return command;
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
        private boolean closed;

        private FakeCommand(List<ReceiveChunk> initialReceives) {
            receives.addAll(initialReceives);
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
                BridgeFrame closeRequest = new FrameParser(TOKEN).accept(item.data()).get(0);
                receives.addAll(chunks(closedFrame(closeRequest.requestId()), 19));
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
            closed = true;
        }

        @Override
        public void close() {
            closed = true;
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
