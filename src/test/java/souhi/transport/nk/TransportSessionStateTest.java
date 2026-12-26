package souhi.transport.nk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

class TransportSessionStateTest {
    @Test
    void distinguishesTheBedrockHandshakeFromTheTransportHandshake() {
        EmbeddedChannel channel = new EmbeddedChannel();
        try {
            TransportPlayerSession session = new TransportPlayerSession(null, channel);
            assertEquals("Timed out waiting for the MOT login and resource-pack exchange", session.loginTimeoutReason());
            session.getState().getLogin().setAwaitingEncryptionHandshake(true);
            assertEquals("Timed out waiting for the MOT Bedrock encryption handshake", session.loginTimeoutReason());
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    @Test
    void motOwnsOnePersistentLoginContextPerConnection() {
        EmbeddedChannel firstChannel = new EmbeddedChannel();
        EmbeddedChannel secondChannel = new EmbeddedChannel();
        try {
            TransportPlayerSession first = new TransportPlayerSession(null, firstChannel);
            TransportPlayerSession second = new TransportPlayerSession(null, secondChannel);

            assertNotNull(first.getState());
            assertNotNull(first.getState().getLogin());
            assertSame(first.getState().getLogin(), first.getState().getLogin());
            assertNotSame(first.getState().getLogin(), second.getState().getLogin());
        } finally {
            firstChannel.finishAndReleaseAll();
            secondChannel.finishAndReleaseAll();
        }
    }
}
