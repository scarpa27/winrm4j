package io.cloudsoft.winrm4j.client;

import java.io.IOException;
import java.io.Writer;
import java.util.List;
import java.util.function.Predicate;

import jakarta.xml.ws.soap.SOAPFaultException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.NodeList;

import io.cloudsoft.winrm4j.client.shell.CommandLine;
import io.cloudsoft.winrm4j.client.shell.CommandStateType;
import io.cloudsoft.winrm4j.client.shell.DesiredStreamType;
import io.cloudsoft.winrm4j.client.shell.Receive;
import io.cloudsoft.winrm4j.client.shell.ReceiveResponse;
import io.cloudsoft.winrm4j.client.shell.StreamType;
import io.cloudsoft.winrm4j.client.wsman.CommandResponse;
import io.cloudsoft.winrm4j.client.wsman.Locale;
import io.cloudsoft.winrm4j.client.wsman.OptionSetType;
import io.cloudsoft.winrm4j.client.wsman.OptionType;
import io.cloudsoft.winrm4j.client.wsman.SelectorSetType;
import io.cloudsoft.winrm4j.client.wsman.SelectorType;

public class ShellCommand implements WinRmShell {
    private static final Logger LOG = LoggerFactory.getLogger(ShellCommand.class.getName());

    private static final String COMMAND_STATE_DONE = "http://schemas.microsoft.com/wbem/wsman/1/windows/shell/CommandState/Done";

    /**
     * If no output is available before the wsman:OperationTimeout expires, the server MUST return a WSManFault with the Code attribute equal to "2150858793"
     * https://msdn.microsoft.com/en-us/library/cc251676.aspx
     */
    static final String WSMAN_FAULT_CODE_OPERATION_TIMEOUT_EXPIRED = "2150858793";

    /**
     * Example response:
     *   [truncated]The request for the Windows Remote Shell with ShellId xxxx-yyyy-ccc... failed because the shell was not found on the server.
     *   Possible causes are: the specified ShellId is incorrect or the shell no longer exi
     */
    private static final String WSMAN_FAULT_CODE_SHELL_WAS_NOT_FOUND = "2150858843";

    private WinRm winrm;
    private SelectorSetType shellSelector;
    private final String shellId;

    private String operationTimeout;
    /**
     * Define if a new Receive request will be send when the server returns a fault with the code
     * {@link #WSMAN_FAULT_CODE_OPERATION_TIMEOUT_EXPIRED}.
     */
    private Predicate<String> retryReceiveAfterOperationTimeout;
    private final Locale locale;

    private int numberOfReceiveCalls;

    public ShellCommand(WinRm winrm, String shellId, String operationTimeout, Predicate<String> retryReceiveAfterOperationTimeout,
            Locale locale) {
        this.winrm = winrm;
        this.shellId = WinRmClient.checkNotNull(shellId, "shellId");
        this.shellSelector = createShellSelector(shellId);
        this.operationTimeout = operationTimeout;
        this.retryReceiveAfterOperationTimeout = retryReceiveAfterOperationTimeout;
        this.locale = locale;
    }

    @Override
    public String shellId() {
        return shellId;
    }

    private SelectorSetType createShellSelector(String shellId) {
        SelectorSetType shellSelector = new SelectorSetType();
        SelectorType sel = new SelectorType();
        sel.setName("ShellId");
        sel.getContent().add(shellId);
        shellSelector.getSelector().add(sel);
        return shellSelector;
    }

    public int execute(String cmd, Writer out, Writer err) {
        return execute(cmd, null, Boolean.FALSE, out, err);
    }
    public int execute(String cmd, List<String> args, Boolean skipCommandShell, Writer out, Writer err) {
        WinRmClient.checkNotNull(cmd, "command");

        numberOfReceiveCalls = 0;

        WinRmCommand command = start(new CommandSpec(cmd, args, skipCommandShell));
        String commandId = command.commandId();

        try {
            return receiveCommand(commandId, out, err);
        } finally {
            try {
                command.terminate();
            } catch (SOAPFaultException soapFault) {
                assertFaultCode(soapFault, WSMAN_FAULT_CODE_SHELL_WAS_NOT_FOUND);
            }
        }
    }

    @Override
    public WinRmCommand start(CommandSpec spec) {
        CommandSpec commandSpec = WinRmClient.checkNotNull(spec, "spec");
        final CommandLine cmdLine = new CommandLine();
        cmdLine.setCommand(commandSpec.command());
        cmdLine.getArguments().addAll(commandSpec.arguments());

        final OptionSetType optionSet = new OptionSetType();
        OptionType consoleModeStdin = new OptionType();
        consoleModeStdin.setName("WINRS_CONSOLEMODE_STDIN");
        consoleModeStdin.setValue("TRUE");
        optionSet.getOption().add(consoleModeStdin);

        if (commandSpec.skipCommandShell() != null) {
            OptionType skipCommandShell = new OptionType();
            skipCommandShell.setName("WINRS_SKIP_CMD_SHELL");
            skipCommandShell.setValue(commandSpec.skipCommandShell().toString().toUpperCase());
            optionSet.getOption().add(skipCommandShell);
        }

        CommandResponse response = winrm.command(cmdLine, WinRmClient.RESOURCE_URI, WinRmClient.MAX_ENVELOPER_SIZE,
                operationTimeout, locale, shellSelector, optionSet);
        return new PersistentCommand(winrm, shellSelector, response.getCommandId(), operationTimeout, locale,
                () -> numberOfReceiveCalls++);
    }

    private int receiveCommand(String commandId, Writer out, Writer err) {
        while(true) {
            final Receive receive = new Receive();
            DesiredStreamType stream = new DesiredStreamType();
            stream.setCommandId(commandId);
            stream.setValue("stdout stderr");
            receive.setDesiredStream(stream);
            final OptionSetType optSetCmd = new OptionSetType();
            OptionType optKeepalive = new OptionType();
            optKeepalive.setName("WSMAN_CMDSHELL_OPTION_KEEPALIVE");
            optKeepalive.setValue("TRUE");
            optSetCmd.getOption().add(optKeepalive);

            try {
                numberOfReceiveCalls++;
                ReceiveResponse receiveResponse = winrm.receive(receive, WinRmClient.RESOURCE_URI, WinRmClient.MAX_ENVELOPER_SIZE, operationTimeout, locale, shellSelector, optSetCmd);
                getStreams(receiveResponse, out, err);

                CommandStateType state = receiveResponse.getCommandState();
                // https://docs.microsoft.com/en-us/openspecs/windows_protocols/ms-wsmv/bd5802af-51ad-4f1b-9a5c-7aa499d5eee9
                // either Done, Running, or Pending
                if (COMMAND_STATE_DONE.equals(state.getState())) {
                    return state.getExitCode().intValue();
                } else {
                    LOG.debug("{} is not done. Response it received: {} / {}", this, state.getState(), receiveResponse);
                }
            } catch (SOAPFaultException soapFault) {
                /**
                 * If such Exception which has a code 2150858793 the client is expected to again trigger immediately a receive request.
                 * https://msdn.microsoft.com/en-us/library/cc251676.aspx
                 */
                LOG.debug("WinRM received exceptional message from windows server, likely due to long-running operation (if so will continue, otherwise will rethrow: "+soapFault);
                assertFaultCode(soapFault, WSMAN_FAULT_CODE_OPERATION_TIMEOUT_EXPIRED,
                        retryReceiveAfterOperationTimeout);
            } catch (LinkageError error) {
                LOG.warn("Error processing exception from windows server; javax.xml.soap and javax.xml.ws.soap likely using incompatible versions, rethrowing: "+error);
                throw error;
            }
        }
    }

    private void assertFaultCode(SOAPFaultException soapFault, String code, Predicate<String> retry) {
        if (hasWsManFaultCode(soapFault, code) && retry.test(code)) {
            LOG.trace("winrm client {} received error 500 response with code {}, response {}", this, code, soapFault);
            return;
        }
        throw soapFault;
    }

    static boolean hasWsManFaultCode(SOAPFaultException soapFault, String code) {
        try {
            NodeList faultDetails = soapFault.getFault().getDetail().getChildNodes();
            for (int i = 0; i < faultDetails.getLength(); i++) {
                if ("WSManFault".equals(faultDetails.item(i).getLocalName())
                        && code.equals(faultDetails.item(i).getAttributes().getNamedItem("Code").getNodeValue())) {
                    return true;
                }
            }
        } catch (NullPointerException e) {
            LOG.debug("Error reading Fault Code {}", soapFault.getFault());
        }
        return false;
    }

    private void assertFaultCode(SOAPFaultException soapFault, String code) {
        assertFaultCode(soapFault, code, x -> true);
    }

    /** @deprecated since 0.6.0. Implementation detail, access will be removed in future versions */
    @Deprecated
    public int getNumberOfReceiveCalls() {
        return numberOfReceiveCalls;
    }

    private void getStreams(ReceiveResponse receiveResponse, Writer out, Writer err) {
        List<StreamType> streams = receiveResponse.getStream();
        for (StreamType s : streams) {
            byte[] value = s.getValue();
            if (value == null) continue;
            if (out != null && "stdout".equals(s.getName())) {
                try {
                    //TODO use passed locale?
                    if (value.length > 0) {
                        out.write(new String(value));
                        out.flush();
                    }
                    if (Boolean.TRUE.equals(s.isEnd())) {
                        out.close();
                    }
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }
            if (err != null && "stderr".equals(s.getName())) {
                try {
                    //TODO use passed locale?
                    if (value.length > 0) {
                        err.write(new String(value));
                        err.flush();
                    }
                    if (Boolean.TRUE.equals(s.isEnd())) {
                        err.close();
                    }
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
    }

    @Override
    public void close() {
        try {
            winrm.delete(WinRmClient.RESOURCE_URI, WinRmClient.MAX_ENVELOPER_SIZE, operationTimeout, locale, shellSelector);
        } catch (SOAPFaultException soapFault) {
            assertFaultCode(soapFault, WSMAN_FAULT_CODE_SHELL_WAS_NOT_FOUND);
        }
    }
}
