package io.cloudsoft.winrm4j.powershell;

import java.util.List;
import java.util.Objects;

/**
 * A safe, display-oriented projection of one PowerShell pipeline output value.
 */
public record PowerShellValue(String kind, List<String> typeNames, String display) {

    public PowerShellValue {
        kind = Objects.requireNonNull(kind, "kind");
        typeNames = List.copyOf(Objects.requireNonNull(typeNames, "typeNames"));
    }
}
