package souhi.transport.nk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.nukkit.network.CompressionProvider;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TransportBatchEncoderTest {
    @Test
    void splitsOutgoingPacketsAtTheTransportLimit() throws Exception {
        List<byte[]> packets = List.of(new byte[700], new byte[700]);
        List<byte[]> batches = new ArrayList<>();

        TransportBatchEncoder.encode(packets, CompressionProvider.NONE, 0, 1024, batches::add);

        assertEquals(2, batches.size());
        assertTrue(batches.stream().allMatch(batch -> batch.length + 1 <= 1024));
    }

    @Test
    void rejectsASinglePacketThatCannotFitInAFrame() {
        assertThrows(IllegalArgumentException.class, () -> TransportBatchEncoder.encode(
            List.of(new byte[1024]), CompressionProvider.NONE, 0, 1024, ignored -> {}));
    }
}
