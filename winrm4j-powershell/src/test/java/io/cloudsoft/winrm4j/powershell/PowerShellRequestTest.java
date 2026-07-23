package io.cloudsoft.winrm4j.powershell;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

import java.time.Duration;

import org.testng.annotations.Test;

public class PowerShellRequestTest {

    @Test
    public void sensitiveRequestsRedactTheirScriptInToString() {
        PowerShellRequest request = PowerShellRequest.script("$password = 'not-for-logs'")
                .withTimeout(Duration.ofSeconds(5))
                .asSensitive();

        assertTrue(request.sensitive());
        assertEquals(request.timeout(), Duration.ofSeconds(5));
        assertFalse(request.toString().contains(request.script()));
        assertTrue(request.toString().contains("<redacted>"));
    }

    @Test
    public void rejectsTimeoutsThatTheBridgeCannotRepresentSafely() {
        IllegalArgumentException failure = expectThrows(IllegalArgumentException.class,
                () -> PowerShellRequest.script("'never sent'").withTimeout(Duration.ofSeconds(Long.MAX_VALUE)));

        assertTrue(failure.getMessage().contains("maximum bridge-supported duration"));
    }
}
