package souhi.transport.nk;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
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

        TransportBatchEncoder.encode(packets, CompressionProvider.NONE, 0, 1024, (prefix, data) -> batches.add(data));

        assertEquals(2, batches.size());
        assertTrue(batches.stream().allMatch(batch -> batch.length + 2 <= 1024));
    }

    @Test
    void onlyTheTransportWriterAddsTheCompressionPrefix() throws Exception {
        List<byte[]> bodies = new ArrayList<>();
        TransportBatchEncoder.encode(List.of(new byte[]{1, 2, 3}), CompressionProvider.NONE, 0, 1024, (prefix, data) -> {
            assertEquals(CompressionProvider.NONE.getPrefix(), prefix.byteValue());
            bodies.add(data);
        });
        assertEquals(1, bodies.size());
        assertArrayEquals(new byte[]{3, 1, 2, 3}, bodies.get(0));
    }

    @Test
    void rejectsASinglePacketThatCannotFitInAFrame() {
        assertThrows(IllegalArgumentException.class, () -> TransportBatchEncoder.encode(
            List.of(new byte[1024]), CompressionProvider.NONE, 0, 1024, (prefix, data) -> {}));
    }
}
