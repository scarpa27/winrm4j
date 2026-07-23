package io.cloudsoft.winrm4j.powershell.bridge;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Encodes bridge frames as an ASCII header followed by an exact number of raw payload bytes.
 */
public final class FrameCodec {

    private final int maxPayloadBytes;

    public FrameCodec() {
        this(BridgeProtocol.DEFAULT_MAX_PAYLOAD_BYTES);
    }

    public FrameCodec(int maxPayloadBytes) {
        this.maxPayloadBytes = BridgeProtocol.requirePayloadLimit(maxPayloadBytes);
    }

    public byte[] encode(BridgeFrame frame) {
        BridgeFrame source = Objects.requireNonNull(frame, "frame");
        byte[] payload = source.payload();
        if (payload.length > maxPayloadBytes) {
            throw new IllegalArgumentException("payload exceeds configured maximum");
        }
        String header = BridgeProtocol.VERSION + " " + source.sessionToken() + " " + source.requestId() + " "
                + payload.length + " " + HexFormat.of().formatHex(sha256(payload)) + "\n";
        byte[] headerBytes = header.getBytes(StandardCharsets.US_ASCII);
        byte[] encoded = Arrays.copyOf(headerBytes, headerBytes.length + payload.length);
        System.arraycopy(payload, 0, encoded, headerBytes.length, payload.length);
        return encoded;
    }

    static byte[] sha256(byte[] payload) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(payload);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
