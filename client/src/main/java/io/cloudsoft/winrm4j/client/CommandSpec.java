package io.cloudsoft.winrm4j.client;

import java.util.List;

/**
 * Immutable description of a command to start in a WS-Man shell.
 */
public record CommandSpec(String command, List<String> arguments, Boolean skipCommandShell) {

    public CommandSpec {
        if (command == null || command.isBlank()) {
            throw new IllegalArgumentException("command must not be blank");
        }
        arguments = arguments == null ? List.of() : List.copyOf(arguments);
    }

    public CommandSpec(String command) {
        this(command, List.of(), Boolean.FALSE);
    }

    public static CommandSpec of(String command) {
        return new CommandSpec(command);
    }
}
