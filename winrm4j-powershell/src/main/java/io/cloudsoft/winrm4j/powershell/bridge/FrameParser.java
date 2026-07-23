package io.cloudsoft.winrm4j.powershell.bridge;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Incrementally parses bridge frames received in arbitrary-sized stdout chunks.
 */
public final class FrameParser {

    private final String expectedSessionToken;
    private final int maxPayloadBytes;
    private final ByteArrayOutputStream header = new ByteArrayOutputStream();

    private PendingFrame pendingFrame;
    private byte[] payload;
    private int payloadBytesRead;

    public FrameParser(String expectedSessionToken) {
        this(expectedSessionToken, BridgeProtocol.DEFAULT_MAX_PAYLOAD_BYTES);
    }

    public FrameParser(String expectedSessionToken, int maxPayloadBytes) {
        this.expectedSessionToken = BridgeProtocol.requireSessionToken(expectedSessionToken);
        this.maxPayloadBytes = BridgeProtocol.requirePayloadLimit(maxPayloadBytes);
    }

    public List<BridgeFrame> accept(byte[] bytes) {
        byte[] input = Objects.requireNonNull(bytes, "bytes");
        List<BridgeFrame> frames = new ArrayList<>();
        for (byte value : input) {
            if (pendingFrame == null) {
                BridgeFrame completed = acceptHeaderByte(value);
                if (completed != null) {
                    frames.add(completed);
                }
            } else {
                payload[payloadBytesRead++] = value;
                if (payloadBytesRead == payload.length) {
                    frames.add(completeFrame());
                }
            }
        }
        return List.copyOf(frames);
    }

    /**
     * Fails if the caller has reached end-of-stream while a frame is incomplete.
     */
    public void finish() {
        if (pendingFrame != null || header.size() > 0) {
            throw new BridgeProtocolException("bridge stream ended mid-frame");
        }
    }

    private BridgeFrame acceptHeaderByte(byte value) {
        if (value == '\n') {
            PendingFrame parsed = parseHeader(header.toString(StandardCharsets.US_ASCII));
            header.reset();
            pendingFrame = parsed;
            payload = new byte[parsed.payloadLength()];
            payloadBytesRead = 0;
            if (payload.length == 0) {
                return completeFrame();
            }
            return null;
        }
        if (header.size() == BridgeProtocol.MAX_HEADER_BYTES) {
            throw new BridgeProtocolException("bridge frame header exceeds maximum length");
        }
        header.write(value);
        return null;
    }

    private BridgeFrame completeFrame() {
        byte[] expectedChecksum = pendingFrame.checksum();
        byte[] actualChecksum = FrameCodec.sha256(payload);
        if (!MessageDigest.isEqual(expectedChecksum, actualChecksum)) {
            resetFrame();
            throw new BridgeProtocolException("bridge frame checksum mismatch");
        }
        BridgeFrame frame = new BridgeFrame(expectedSessionToken, pendingFrame.requestId(), payload);
        resetFrame();
        return frame;
    }

    private void resetFrame() {
        pendingFrame = null;
        payload = null;
        payloadBytesRead = 0;
    }

    private PendingFrame parseHeader(String headerText) {
        String[] fields = headerText.split(" ", -1);
        if (fields.length != 5 || !BridgeProtocol.VERSION.equals(fields[0])) {
            throw new BridgeProtocolException("unsupported bridge frame header");
        }
        if (!expectedSessionToken.equals(fields[1])) {
            throw new BridgeProtocolException("bridge frame session token mismatch");
        }
        UUID requestId;
        try {
            requestId = UUID.fromString(fields[2]);
        } catch (IllegalArgumentException e) {
            throw new BridgeProtocolException("bridge frame request ID is invalid", e);
        }
        int payloadLength = parsePayloadLength(fields[3]);
        byte[] checksum = parseChecksum(fields[4]);
        return new PendingFrame(requestId, payloadLength, checksum);
    }

    private int parsePayloadLength(String value) {
        try {
            long parsed = Long.parseLong(value);
            if (parsed < 0 || parsed > maxPayloadBytes) {
                throw new BridgeProtocolException("bridge frame payload length exceeds maximum");
            }
            return Math.toIntExact(parsed);
        } catch (NumberFormatException | ArithmeticException e) {
            throw new BridgeProtocolException("bridge frame payload length is invalid", e);
        }
    }

    private static byte[] parseChecksum(String value) {
        try {
            byte[] checksum = HexFormat.of().parseHex(value);
            if (checksum.length != 32) {
                throw new BridgeProtocolException("bridge frame checksum has invalid length");
            }
            return checksum;
        } catch (IllegalArgumentException e) {
            throw new BridgeProtocolException("bridge frame checksum is invalid", e);
        }
    }

    private record PendingFrame(UUID requestId, int payloadLength, byte[] checksum) {
        private PendingFrame {
            checksum = Arrays.copyOf(checksum, checksum.length);
        }

        @Override
        public byte[] checksum() {
            return Arrays.copyOf(checksum, checksum.length);
        }
    }
}
