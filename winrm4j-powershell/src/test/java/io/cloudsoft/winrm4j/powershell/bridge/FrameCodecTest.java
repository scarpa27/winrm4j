package io.cloudsoft.winrm4j.powershell.bridge;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.expectThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.testng.annotations.Test;

public class FrameCodecTest {

    private static final String SESSION_TOKEN = "9VdEau4cYxbELzT5xB5NCaQx";

    @Test
    public void parsesFramesSplitAcrossArbitraryChunks() {
        BridgeFrame expected = new BridgeFrame(SESSION_TOKEN, UUID.randomUUID(), "{\"type\":\"execute\"}".getBytes(UTF_8));
        byte[] encoded = new FrameCodec().encode(expected);
        FrameParser parser = new FrameParser(SESSION_TOKEN);

        List<BridgeFrame> actual = new ArrayList<>();
        for (int offset = 0; offset < encoded.length; offset += 3) {
            actual.addAll(parser.accept(Arrays.copyOfRange(encoded, offset, Math.min(encoded.length, offset + 3))));
        }
        parser.finish();

        assertEquals(actual.size(), 1);
        assertEquals(actual.get(0).sessionToken(), expected.sessionToken());
        assertEquals(actual.get(0).requestId(), expected.requestId());
        assertEquals(actual.get(0).payload(), expected.payload());
    }

    @Test
    public void parsesMultipleFramesInOneChunk() {
        FrameCodec codec = new FrameCodec();
        BridgeFrame first = new BridgeFrame(SESSION_TOKEN, UUID.randomUUID(), "first".getBytes(UTF_8));
        BridgeFrame second = new BridgeFrame(SESSION_TOKEN, UUID.randomUUID(), "second".getBytes(UTF_8));
        byte[] firstEncoded = codec.encode(first);
        byte[] secondEncoded = codec.encode(second);
        byte[] combined = Arrays.copyOf(firstEncoded, firstEncoded.length + secondEncoded.length);
        System.arraycopy(secondEncoded, 0, combined, firstEncoded.length, secondEncoded.length);

        List<BridgeFrame> actual = new FrameParser(SESSION_TOKEN).accept(combined);

        assertEquals(actual.size(), 2);
        assertEquals(actual.get(0).payload(), first.payload());
        assertEquals(actual.get(1).payload(), second.payload());
    }

    @Test
    public void parsesAnEmptyPayloadWithoutLosingFrameAlignment() {
        BridgeFrame expected = new BridgeFrame(SESSION_TOKEN, UUID.randomUUID(), new byte[0]);

        List<BridgeFrame> actual = new FrameParser(SESSION_TOKEN).accept(new FrameCodec().encode(expected));

        assertEquals(actual.size(), 1);
        assertEquals(actual.get(0).requestId(), expected.requestId());
        assertEquals(actual.get(0).payload(), new byte[0]);
    }

    @Test
    public void rejectsCorruptPayloadAndUnexpectedSessionToken() {
        BridgeFrame frame = new BridgeFrame(SESSION_TOKEN, UUID.randomUUID(), "payload".getBytes(UTF_8));
        byte[] corruptPayload = new FrameCodec().encode(frame);
        corruptPayload[corruptPayload.length - 1] ^= 1;

        assertEquals(expectThrows(BridgeProtocolException.class,
                () -> new FrameParser(SESSION_TOKEN).accept(corruptPayload)).getMessage(), "bridge frame checksum mismatch");

        assertEquals(expectThrows(BridgeProtocolException.class,
                () -> new FrameParser("aaaaaaaaaaaaaaaa").accept(new FrameCodec().encode(frame))).getMessage(),
                "bridge frame session token mismatch");
    }

    @Test
    public void rejectsOversizedDeclaredPayloadBeforeAllocating() {
        String header = BridgeProtocol.VERSION + " " + SESSION_TOKEN + " " + UUID.randomUUID() + " 9 "
                + "0000000000000000000000000000000000000000000000000000000000000000\n";

        assertEquals(expectThrows(BridgeProtocolException.class,
                () -> new FrameParser(SESSION_TOKEN, 8).accept(header.getBytes(UTF_8))).getMessage(),
                "bridge frame payload length exceeds maximum");
    }
}
