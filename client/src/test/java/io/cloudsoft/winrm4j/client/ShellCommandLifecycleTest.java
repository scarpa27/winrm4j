package io.cloudsoft.winrm4j.client;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

import java.lang.reflect.Proxy;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.testng.annotations.Test;

import io.cloudsoft.winrm4j.client.shell.CommandStateType;
import io.cloudsoft.winrm4j.client.shell.ReceiveResponse;
import io.cloudsoft.winrm4j.client.shell.Send;
import io.cloudsoft.winrm4j.client.shell.StreamType;
import io.cloudsoft.winrm4j.client.wsman.CommandResponse;
import io.cloudsoft.winrm4j.client.wsman.Signal;

public class ShellCommandLifecycleTest {

    @Test
    public void startSendReceiveAndCloseUseOneCommandHandle() {
        List<RecordedCall> calls = new ArrayList<>();
        WinRm winrm = recordingWinRm(calls);
        ShellCommand shell = new ShellCommand(winrm, "shell-1", "PT60S", ignored -> true, null);

        WinRmCommand command = shell.start(new CommandSpec("powershell.exe", List.of("-NoLogo"), true));
        assertEquals(command.commandId(), "command-1");
        assertEquals(shell.shellId(), "shell-1");

        byte[] frame = "PWSHBRIDGE/1 payload".getBytes(UTF_8);
        command.send(frame, true);
        frame[0] = 'X';
        command.send("PWSHBRIDGE/1 second-payload".getBytes(UTF_8), false);

        ReceiveChunk chunk = command.receive();
        assertFalse(chunk.operationTimedOut());
        assertTrue(chunk.isDone());
        assertEquals(chunk.state(), RemoteCommandState.DONE);
        assertEquals(chunk.exitCode(), Integer.valueOf(7));
        assertEquals(new String(chunk.stdout().get(0), UTF_8), "out");
        assertEquals(new String(chunk.stderr().get(0), UTF_8), "err");

        command.close();
        command.close();
        shell.close();

        assertEquals(methodNames(calls), List.of("command", "send", "send", "receive", "signal", "delete"));
        Send send = (Send) calls.get(1).arguments()[0];
        StreamType stdin = send.getStream().get(0);
        assertEquals(stdin.getName(), "stdin");
        assertEquals(stdin.getCommandId(), "command-1");
        assertTrue(stdin.isEnd());
        assertEquals(new String(stdin.getValue(), UTF_8), "PWSHBRIDGE/1 payload");

        Send secondSend = (Send) calls.get(2).arguments()[0];
        assertEquals(new String(secondSend.getStream().get(0).getValue(), UTF_8), "PWSHBRIDGE/1 second-payload");
        assertFalse(secondSend.getStream().get(0).isEnd());

        Signal signal = (Signal) calls.get(4).arguments()[0];
        assertEquals(signal.getCommandId(), "command-1");
    }

    private static WinRm recordingWinRm(List<RecordedCall> calls) {
        CommandResponse commandResponse = new CommandResponse();
        commandResponse.setCommandId("command-1");

        ReceiveResponse receiveResponse = new ReceiveResponse();
        receiveResponse.getStream().add(stream("stdout", "out"));
        receiveResponse.getStream().add(stream("stderr", "err"));
        CommandStateType state = new CommandStateType();
        state.setState("http://schemas.microsoft.com/wbem/wsman/1/windows/shell/CommandState/Done");
        state.setExitCode(BigInteger.valueOf(7));
        receiveResponse.setCommandState(state);

        return (WinRm) Proxy.newProxyInstance(WinRm.class.getClassLoader(), new Class<?>[] { WinRm.class },
                (proxy, method, arguments) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "toString" -> "recording-winrm";
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == arguments[0];
                            default -> null;
                        };
                    }
                    calls.add(new RecordedCall(method.getName(), arguments == null ? new Object[0] : arguments));
                    return switch (method.getName()) {
                        case "command" -> commandResponse;
                        case "receive" -> receiveResponse;
                        default -> null;
                    };
                });
    }

    private static StreamType stream(String name, String value) {
        StreamType stream = new StreamType();
        stream.setName(name);
        stream.setValue(value.getBytes(UTF_8));
        return stream;
    }

    private static List<String> methodNames(List<RecordedCall> calls) {
        return calls.stream().map(RecordedCall::method).toList();
    }

    private record RecordedCall(String method, Object[] arguments) {
        private RecordedCall {
            arguments = Arrays.copyOf(arguments, arguments.length);
        }
    }
}
