package io.cloudsoft.winrm4j.client;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import jakarta.xml.ws.soap.SOAPFaultException;

import io.cloudsoft.winrm4j.client.shell.CommandStateType;
import io.cloudsoft.winrm4j.client.shell.DesiredStreamType;
import io.cloudsoft.winrm4j.client.shell.Receive;
import io.cloudsoft.winrm4j.client.shell.ReceiveResponse;
import io.cloudsoft.winrm4j.client.shell.Send;
import io.cloudsoft.winrm4j.client.shell.StreamType;
import io.cloudsoft.winrm4j.client.wsman.Locale;
import io.cloudsoft.winrm4j.client.wsman.OptionSetType;
import io.cloudsoft.winrm4j.client.wsman.OptionType;
import io.cloudsoft.winrm4j.client.wsman.SelectorSetType;
import io.cloudsoft.winrm4j.client.wsman.Signal;

/**
 * Low-level command handle with explicit Send, Receive, and termination operations.
 */
final class PersistentCommand implements WinRmCommand {

    private final WinRm winrm;
    private final SelectorSetType shellSelector;
    private final String commandId;
    private final String operationTimeout;
    private final Locale locale;
    private final Runnable receiveCallCounter;

    private RemoteCommandState status = RemoteCommandState.UNKNOWN;
    private boolean terminated;

    PersistentCommand(WinRm winrm, SelectorSetType shellSelector, String commandId, String operationTimeout,
            Locale locale, Runnable receiveCallCounter) {
        this.winrm = Objects.requireNonNull(winrm, "winrm");
        this.shellSelector = Objects.requireNonNull(shellSelector, "shellSelector");
        this.commandId = Objects.requireNonNull(commandId, "commandId");
        this.operationTimeout = Objects.requireNonNull(operationTimeout, "operationTimeout");
        this.locale = locale;
        this.receiveCallCounter = Objects.requireNonNull(receiveCallCounter, "receiveCallCounter");
    }

    @Override
    public String commandId() {
        return commandId;
    }

    @Override
    public synchronized void send(byte[] data, boolean endOfStream) {
        ensureOpen();
        byte[] payload = Arrays.copyOf(Objects.requireNonNull(data, "data"), data.length);

        StreamType stdin = new StreamType();
        stdin.setName("stdin");
        stdin.setCommandId(commandId);
        stdin.setValue(payload);
        stdin.setEnd(endOfStream);

        Send request = new Send();
        request.getStream().add(stdin);
        winrm.send(request, WinRmClient.RESOURCE_URI, WinRmClient.MAX_ENVELOPER_SIZE, operationTimeout, locale,
                shellSelector, null);
    }

    @Override
    public synchronized ReceiveChunk receive(ReceiveOptions options) {
        ensureOpen();
        ReceiveOptions effectiveOptions = Objects.requireNonNull(options, "options");

        Receive request = new Receive();
        DesiredStreamType stream = new DesiredStreamType();
        stream.setCommandId(commandId);
        stream.setValue(effectiveOptions.desiredStreams());
        request.setDesiredStream(stream);

        OptionSetType optionSet = null;
        if (effectiveOptions.keepAlive()) {
            optionSet = new OptionSetType();
            OptionType keepAlive = new OptionType();
            keepAlive.setName("WSMAN_CMDSHELL_OPTION_KEEPALIVE");
            keepAlive.setValue("TRUE");
            optionSet.getOption().add(keepAlive);
        }

        try {
            receiveCallCounter.run();
            ReceiveResponse response = winrm.receive(request, WinRmClient.RESOURCE_URI, WinRmClient.MAX_ENVELOPER_SIZE,
                    operationTimeout, locale, shellSelector, optionSet);
            return toChunk(response);
        } catch (SOAPFaultException soapFault) {
            if (ShellCommand.hasWsManFaultCode(soapFault,
                    ShellCommand.WSMAN_FAULT_CODE_OPERATION_TIMEOUT_EXPIRED)) {
                return new ReceiveChunk(List.of(), List.of(), status, null, true);
            }
            throw soapFault;
        }
    }

    @Override
    public synchronized RemoteCommandState status() {
        return status;
    }

    @Override
    public synchronized void terminate() {
        if (terminated) {
            return;
        }
        Signal signal = new Signal();
        signal.setCommandId(commandId);
        signal.setCode("http://schemas.microsoft.com/wbem/wsman/1/windows/shell/signal/terminate");
        winrm.signal(signal, WinRmClient.RESOURCE_URI, WinRmClient.MAX_ENVELOPER_SIZE, operationTimeout, locale,
                shellSelector);
        terminated = true;
    }

    @Override
    public void close() {
        terminate();
    }

    private ReceiveChunk toChunk(ReceiveResponse response) {
        List<byte[]> stdout = new ArrayList<>();
        List<byte[]> stderr = new ArrayList<>();
        for (StreamType stream : response.getStream()) {
            byte[] value = stream.getValue();
            if (value == null) {
                continue;
            }
            if ("stdout".equals(stream.getName())) {
                stdout.add(value);
            } else if ("stderr".equals(stream.getName())) {
                stderr.add(value);
            }
        }

        CommandStateType commandState = response.getCommandState();
        Integer exitCode = null;
        if (commandState != null) {
            status = toStatus(commandState.getState());
            BigInteger rawExitCode = commandState.getExitCode();
            if (rawExitCode != null) {
                exitCode = rawExitCode.intValue();
            }
        }
        return new ReceiveChunk(stdout, stderr, status, exitCode, false);
    }

    private static RemoteCommandState toStatus(String value) {
        if (value == null) {
            return RemoteCommandState.UNKNOWN;
        }
        if (value.endsWith("/Pending")) {
            return RemoteCommandState.PENDING;
        }
        if (value.endsWith("/Running")) {
            return RemoteCommandState.RUNNING;
        }
        if (value.endsWith("/Done")) {
            return RemoteCommandState.DONE;
        }
        return RemoteCommandState.UNKNOWN;
    }

    private void ensureOpen() {
        if (terminated) {
            throw new IllegalStateException("command has been terminated");
        }
    }
}
