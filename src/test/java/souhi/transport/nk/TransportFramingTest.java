package souhi.transport.nk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.TooLongFrameException;
import org.junit.jupiter.api.Test;

class TransportFramingTest {
    @Test
    void acceptsMaximumEncryptedFrameIncludingAeadAndLengthOverhead() {
        int plaintextLimit = 1024;
        int encryptedBytes = plaintextLimit + 26;
        ByteBuf frame = Unpooled.buffer(encryptedBytes + 4).writeInt(encryptedBytes).writeZero(encryptedBytes);
        EmbeddedChannel channel = new EmbeddedChannel(TransportChannelInitializer.frameDecoder(plaintextLimit));

        assertTrue(channel.writeInbound(frame));
        ByteBuf decoded = channel.readInbound();
        assertEquals(encryptedBytes, decoded.readableBytes());
        decoded.release();
        channel.finishAndReleaseAll();
    }

    @Test
    void rejectsFrameAboveConfiguredPlaintextLimit() {
        int plaintextLimit = 1024;
        int encryptedBytes = plaintextLimit + 27;
        ByteBuf frame = Unpooled.buffer(encryptedBytes + 4).writeInt(encryptedBytes).writeZero(encryptedBytes);
        EmbeddedChannel channel = new EmbeddedChannel(TransportChannelInitializer.frameDecoder(plaintextLimit));

        assertThrows(TooLongFrameException.class, () -> channel.writeInbound(frame));
        channel.finishAndReleaseAll();
    }
}
