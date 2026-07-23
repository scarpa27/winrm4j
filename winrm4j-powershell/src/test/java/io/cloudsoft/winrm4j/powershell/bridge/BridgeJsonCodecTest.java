package io.cloudsoft.winrm4j.powershell.bridge;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.testng.annotations.Test;

import io.cloudsoft.winrm4j.powershell.CaptureOptions;
import io.cloudsoft.winrm4j.powershell.PipelineState;
import io.cloudsoft.winrm4j.powershell.PowerShellProtocolException;
import io.cloudsoft.winrm4j.powershell.PowerShellRequest;
import io.cloudsoft.winrm4j.powershell.PowerShellResult;
import io.cloudsoft.winrm4j.powershell.SessionHealth;

public class BridgeJsonCodecTest {

    private static final String SESSION_TOKEN = "vE1VmBGjoq0acK_B_QWL8pJ-";

    @Test
    public void decodesAReadyHandshakeOnlyForTheExpectedSessionAndProtocol() {
        String json = "{\"type\":\"ready\",\"requestId\":\"00000000-0000-0000-0000-000000000000\","
                + "\"sessionToken\":\"" + SESSION_TOKEN + "\",\"protocolVersion\":\"PWSHBRIDGE/1\","
                + "\"powerShellVersion\":\"7.6.4\"}";

        BridgeReady ready = new BridgeJsonCodec().decodeReady(
                new BridgeFrame(SESSION_TOKEN, new UUID(0, 0), json.getBytes(UTF_8)));

        assertEquals(ready.sessionToken(), SESSION_TOKEN);
        assertEquals(ready.powerShellVersion(), "7.6.4");
    }

    @Test
    public void encodesAndDecodesTheFinalCloseHandshake() {
        UUID requestId = UUID.randomUUID();
        BridgeJsonCodec codec = new BridgeJsonCodec();
        BridgeFrame request = codec.encodeClose(SESSION_TOKEN, requestId);
        Map<?, ?> requestPayload = (Map<?, ?>) Json.parse(new String(request.payload(), UTF_8));
        String response = "{\"type\":\"closed\",\"requestId\":\"" + requestId + "\"}";

        assertEquals(requestPayload.get("type"), "close");
        codec.decodeClosed(new BridgeFrame(SESSION_TOKEN, requestId, response.getBytes(UTF_8)));
    }

    @Test
    public void rejectsAnInvalidReadyHandshake() {
        UUID requestId = UUID.randomUUID();
        String json = "{\"type\":\"ready\",\"requestId\":\"" + requestId + "\",\"sessionToken\":\""
                + SESSION_TOKEN + "\",\"protocolVersion\":\"PWSHBRIDGE/9\",\"powerShellVersion\":\"7\"}";

        assertTrue(expectThrows(PowerShellProtocolException.class,
                () -> new BridgeJsonCodec().decodeReady(new BridgeFrame(SESSION_TOKEN, requestId, json.getBytes(UTF_8))))
                .getMessage().contains("zero request ID"));
    }

    @Test
    public void encodesRequestWithUnicodeAndCapturePolicy() {
        UUID requestId = UUID.randomUUID();
        PowerShellRequest request = new PowerShellRequest(requestId, "Set-Location 'C:\\Δ'\n$env:MODE = 'test'",
                Duration.ofSeconds(17), new CaptureOptions(true, true, false, false, false, true, true), true);

        BridgeFrame frame = new BridgeJsonCodec().encodeRequest(SESSION_TOKEN, request);
        Map<?, ?> body = (Map<?, ?>) Json.parse(new String(frame.payload(), UTF_8));

        assertEquals(frame.requestId(), requestId);
        assertEquals(body.get("type"), "execute");
        assertEquals(body.get("requestId"), requestId.toString());
        assertEquals(body.get("script"), request.script());
        assertEquals(body.get("timeoutMs"), Long.valueOf(17_000));
        assertEquals(((Map<?, ?>) body.get("capture")).get("progress"), Boolean.TRUE);
        assertEquals(body.get("sensitive"), Boolean.TRUE);
    }

    @Test
    public void decodesStructuredResultWithoutInferringSuccessFromOutput() {
        UUID requestId = UUID.randomUUID();
        String json = ("{\"type\":\"result\",\"requestId\":\"%s\",\"pipelineState\":\"Completed\","
                + "\"hadErrors\":true,\"output\":[{\"kind\":\"object\",\"typeNames\":[\"System.String\"],"
                + "\"display\":\"error but expected\"}],\"errors\":[{\"message\":\"non-terminating error\","
                + "\"category\":\"InvalidOperation\",\"fullyQualifiedErrorId\":\"Example\",\"raw\":\"details\"}],"
                + "\"warnings\":[{\"message\":\"warning\"}],\"verbose\":[],\"debug\":[],\"information\":[],"
                + "\"progress\":[{\"message\":\"50 percent\"}],"
                + "\"nativeExitCode\":-7,\"nativeCommandInvoked\":true,\"durationMs\":31,\"sessionHealth\":\"READY\"}")
                .formatted(requestId);

        PowerShellResult result = new BridgeJsonCodec().decodeResult(
                new BridgeFrame(SESSION_TOKEN, requestId, json.getBytes(UTF_8)));

        assertEquals(result.requestId(), requestId);
        assertEquals(result.state(), PipelineState.COMPLETED);
        assertTrue(result.hadErrors());
        assertFalse(result.isSuccessful());
        assertEquals(result.output().get(0).display(), "error but expected");
        assertEquals(result.errors().get(0).fullyQualifiedErrorId(), "Example");
        assertEquals(result.progress().get(0).message(), "50 percent");
        assertEquals(result.nativeExitCode(), Integer.valueOf(-7));
        assertTrue(result.nativeCommandInvoked());
        assertEquals(result.duration(), Duration.ofMillis(31));
        assertEquals(result.sessionHealth(), SessionHealth.READY);
    }

    @Test
    public void rejectsMismatchedRequestIdsAndMalformedJson() {
        UUID frameId = UUID.randomUUID();
        UUID payloadId = UUID.randomUUID();
        String mismatch = "{\"type\":\"result\",\"requestId\":\"" + payloadId
                + "\",\"pipelineState\":\"Completed\",\"hadErrors\":false,\"durationMs\":0}";

        assertEquals(expectThrows(PowerShellProtocolException.class,
                () -> new BridgeJsonCodec().decodeResult(new BridgeFrame(SESSION_TOKEN, frameId, mismatch.getBytes(UTF_8))))
                .getMessage(), "bridge payload request ID does not match frame header");

        assertTrue(expectThrows(PowerShellProtocolException.class,
                () -> new BridgeJsonCodec().decodeResult(new BridgeFrame(SESSION_TOKEN, frameId,
                        "{\"type\":\"result\"".getBytes(UTF_8))))
                .getMessage().contains("JSON offset"));
    }

    @Test
    public void treatsANonZeroNativeExitAsUnsuccessful() {
        UUID requestId = UUID.randomUUID();
        String json = ("{\"type\":\"result\",\"requestId\":\"%s\",\"pipelineState\":\"Completed\","
                + "\"hadErrors\":false,\"nativeExitCode\":7,\"nativeCommandInvoked\":true,\"durationMs\":0}")
                .formatted(requestId);

        assertFalse(new BridgeJsonCodec().decodeResult(
                new BridgeFrame(SESSION_TOKEN, requestId, json.getBytes(UTF_8))).isSuccessful());
    }
}
