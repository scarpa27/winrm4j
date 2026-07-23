package io.cloudsoft.winrm4j.powershell.bridge;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.testng.annotations.Test;

import io.cloudsoft.winrm4j.powershell.PowerShellProtocolException;

public class JsonTest {

    @Test
    public void roundTripsNestedJsonWithEscapes() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("message", "one\ntwo Δ");
        value.put("values", Arrays.asList(1L, false, null));

        assertEquals(Json.parse(Json.write(value)), value);
    }

    @Test
    public void rejectsDuplicateKeysAndFloatingPointNumbers() {
        assertTrue(expectThrows(PowerShellProtocolException.class, () -> Json.parse("{\"key\":1,\"key\":2}"))
                .getMessage().startsWith("duplicate JSON object key"));
        assertTrue(expectThrows(PowerShellProtocolException.class, () -> Json.parse("1.5"))
                .getMessage().startsWith("bridge JSON accepts integer numbers only"));
    }
}
