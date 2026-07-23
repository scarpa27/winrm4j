package io.cloudsoft.winrm4j.powershell.bridge;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import io.cloudsoft.winrm4j.powershell.CaptureOptions;
import io.cloudsoft.winrm4j.powershell.PipelineState;
import io.cloudsoft.winrm4j.powershell.PowerShellProtocolException;
import io.cloudsoft.winrm4j.powershell.PowerShellRecord;
import io.cloudsoft.winrm4j.powershell.PowerShellRequest;
import io.cloudsoft.winrm4j.powershell.PowerShellResult;
import io.cloudsoft.winrm4j.powershell.PowerShellValue;
import io.cloudsoft.winrm4j.powershell.SessionHealth;

/**
 * Strict JSON mapping between the public PowerShell model and bridge-frame payloads.
 */
public final class BridgeJsonCodec {

    /**
     * Decodes and validates the one-time bridge readiness handshake.
     */
    public BridgeReady decodeReady(BridgeFrame frame) {
        BridgeFrame source = Objects.requireNonNull(frame, "frame");
        if (!new UUID(0, 0).equals(source.requestId())) {
            throw new PowerShellProtocolException("bridge ready frame must use the zero request ID");
        }
        Map<String, Object> payload = object(Json.parse(new String(source.payload(), UTF_8)), "payload");
        if (!"ready".equals(requiredString(payload, "type"))) {
            throw new PowerShellProtocolException("unexpected bridge handshake type");
        }
        UUID requestId = uuid(requiredString(payload, "requestId"));
        if (!source.requestId().equals(requestId)) {
            throw new PowerShellProtocolException("bridge payload request ID does not match frame header");
        }
        String sessionToken = requiredString(payload, "sessionToken");
        if (!source.sessionToken().equals(sessionToken)) {
            throw new PowerShellProtocolException("bridge ready session token does not match frame header");
        }
        if (!BridgeProtocol.VERSION.equals(requiredString(payload, "protocolVersion"))) {
            throw new PowerShellProtocolException("unsupported bridge protocol version");
        }
        return new BridgeReady(sessionToken, requiredString(payload, "powerShellVersion"));
    }

    public BridgeFrame encodeRequest(String sessionToken, PowerShellRequest request) {
        PowerShellRequest source = Objects.requireNonNull(request, "request");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "execute");
        payload.put("requestId", source.requestId().toString());
        payload.put("script", source.script());
        payload.put("timeoutMs", source.timeout().toMillis());
        payload.put("capture", capture(source.capture()));
        payload.put("sensitive", source.sensitive());
        return new BridgeFrame(sessionToken, source.requestId(), Json.write(payload).getBytes(UTF_8));
    }

    /**
     * Creates the final control message for a normally closing bridge session.
     */
    public BridgeFrame encodeClose(String sessionToken, UUID requestId) {
        UUID source = Objects.requireNonNull(requestId, "requestId");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "close");
        payload.put("requestId", source.toString());
        return new BridgeFrame(sessionToken, source, Json.write(payload).getBytes(UTF_8));
    }

    /**
     * Validates the acknowledgement for a final bridge close request.
     */
    public void decodeClosed(BridgeFrame frame) {
        BridgeFrame source = Objects.requireNonNull(frame, "frame");
        Map<String, Object> payload = object(Json.parse(new String(source.payload(), UTF_8)), "payload");
        if (!"closed".equals(requiredString(payload, "type"))) {
            throw new PowerShellProtocolException("unexpected bridge close response type");
        }
        UUID requestId = uuid(requiredString(payload, "requestId"));
        if (!source.requestId().equals(requestId)) {
            throw new PowerShellProtocolException("bridge payload request ID does not match frame header");
        }
    }

    public PowerShellResult decodeResult(BridgeFrame frame) {
        BridgeFrame source = Objects.requireNonNull(frame, "frame");
        Map<String, Object> payload = object(Json.parse(new String(source.payload(), UTF_8)), "payload");
        String type = requiredString(payload, "type");
        if ("protocol-error".equals(type)) {
            throw new PowerShellProtocolException("remote bridge protocol error: " + requiredString(payload, "message"));
        }
        if (!"result".equals(type)) {
            throw new PowerShellProtocolException("unexpected bridge response type: " + type);
        }

        UUID requestId = uuid(requiredString(payload, "requestId"));
        if (!source.requestId().equals(requestId)) {
            throw new PowerShellProtocolException("bridge payload request ID does not match frame header");
        }
        PipelineState state = PipelineState.fromWireValue(requiredString(payload, "pipelineState"));
        boolean hadErrors = requiredBoolean(payload, "hadErrors");
        return new PowerShellResult(
                requestId,
                state,
                hadErrors,
                values(payload),
                records(payload, "errors"),
                records(payload, "warnings"),
                records(payload, "verbose"),
                records(payload, "debug"),
                records(payload, "information"),
                records(payload, "progress"),
                optionalInteger(payload, "nativeExitCode"),
                optionalBoolean(payload, "nativeCommandInvoked", false),
                Duration.ofMillis(requiredNonNegativeLong(payload, "durationMs")),
                SessionHealth.fromWireValue(optionalString(payload, "sessionHealth")));
    }

    private static Map<String, Object> capture(CaptureOptions options) {
        Map<String, Object> capture = new LinkedHashMap<>();
        capture.put("output", options.output());
        capture.put("errors", options.errors());
        capture.put("warnings", options.warnings());
        capture.put("verbose", options.verbose());
        capture.put("debug", options.debug());
        capture.put("information", options.information());
        capture.put("progress", options.progress());
        return capture;
    }

    private static List<PowerShellValue> values(Map<String, Object> payload) {
        List<PowerShellValue> result = new ArrayList<>();
        for (Object value : optionalArray(payload, "output")) {
            Map<String, Object> item = object(value, "output item");
            result.add(new PowerShellValue(requiredString(item, "kind"), strings(item, "typeNames"),
                    optionalString(item, "display")));
        }
        return List.copyOf(result);
    }

    private static List<PowerShellRecord> records(Map<String, Object> payload, String field) {
        List<PowerShellRecord> result = new ArrayList<>();
        for (Object value : optionalArray(payload, field)) {
            Map<String, Object> item = object(value, field + " item");
            result.add(new PowerShellRecord(requiredString(item, "message"), optionalString(item, "category"),
                    optionalString(item, "fullyQualifiedErrorId"), optionalString(item, "raw")));
        }
        return List.copyOf(result);
    }

    private static List<String> strings(Map<String, Object> payload, String field) {
        List<String> result = new ArrayList<>();
        for (Object value : optionalArray(payload, field)) {
            if (!(value instanceof String text)) {
                throw new PowerShellProtocolException(field + " must contain only strings");
            }
            result.add(text);
        }
        return List.copyOf(result);
    }

    private static Map<String, Object> object(Object value, String field) {
        if (!(value instanceof Map<?, ?> raw)) {
            throw new PowerShellProtocolException(field + " must be an object");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new PowerShellProtocolException(field + " contains a non-string key");
            }
            result.put(key, entry.getValue());
        }
        return result;
    }

    private static List<?> optionalArray(Map<String, Object> payload, String field) {
        Object value = payload.get(field);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new PowerShellProtocolException(field + " must be an array");
        }
        return list;
    }

    private static String requiredString(Map<String, Object> payload, String field) {
        String value = optionalString(payload, field);
        if (value == null) {
            throw new PowerShellProtocolException(field + " is required and must be a string");
        }
        return value;
    }

    private static String optionalString(Map<String, Object> payload, String field) {
        Object value = payload.get(field);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new PowerShellProtocolException(field + " must be a string");
        }
        return text;
    }

    private static boolean requiredBoolean(Map<String, Object> payload, String field) {
        Object value = payload.get(field);
        if (!(value instanceof Boolean flag)) {
            throw new PowerShellProtocolException(field + " is required and must be a boolean");
        }
        return flag;
    }

    private static boolean optionalBoolean(Map<String, Object> payload, String field, boolean defaultValue) {
        Object value = payload.get(field);
        if (value == null) {
            return defaultValue;
        }
        if (!(value instanceof Boolean flag)) {
            throw new PowerShellProtocolException(field + " must be a boolean");
        }
        return flag;
    }

    private static long requiredNonNegativeLong(Map<String, Object> payload, String field) {
        Object value = payload.get(field);
        if (!(value instanceof Long number) || number < 0) {
            throw new PowerShellProtocolException(field + " is required and must be a non-negative integer");
        }
        return number;
    }

    private static Integer optionalInteger(Map<String, Object> payload, String field) {
        Object value = payload.get(field);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Long number) || number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) {
            throw new PowerShellProtocolException(field + " must be a 32-bit integer");
        }
        return number.intValue();
    }

    private static UUID uuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new PowerShellProtocolException("requestId is not a UUID", e);
        }
    }
}
