package souhi.transport.nk;

import cn.nukkit.network.CompressionProvider;
import cn.nukkit.utils.BinaryStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class TransportBatchEncoder {
    private TransportBatchEncoder() {}

    static void encode(List<byte[]> packets, CompressionProvider compression, int compressionLevel,
                       int maxFrameBytes, Consumer<byte[]> output) throws Exception {
        List<byte[]> batch = new ArrayList<>();
        int batchBytes = 0;
        for (byte[] packet : packets) {
            int packetSize = unsignedVarIntSize(packet.length) + packet.length;
            if (!batch.isEmpty() && batchBytes + packetSize > maxFrameBytes - 2) {
                encode(batch, 0, batch.size(), compression, compressionLevel, maxFrameBytes, output);
                batch.clear();
                batchBytes = 0;
            }
            batch.add(packet);
            batchBytes += packetSize;
            if (batchBytes > maxFrameBytes - 2) {
                encode(batch, 0, batch.size(), compression, compressionLevel, maxFrameBytes, output);
                batch.clear();
                batchBytes = 0;
            }
        }
        if (!batch.isEmpty()) {
            encode(batch, 0, batch.size(), compression, compressionLevel, maxFrameBytes, output);
        }
    }

    private static void encode(List<byte[]> packets, int start, int end, CompressionProvider compression,
                               int compressionLevel, int maxFrameBytes, Consumer<byte[]> output) throws Exception {
        BinaryStream batch = new BinaryStream();
        for (int i = start; i < end; i++) {
            byte[] packet = packets.get(i);
            batch.putUnsignedVarInt(packet.length);
            batch.put(packet);
        }

        byte prefix = compression.getPrefix();
        byte[] compressed = compression.compress(batch, compressionLevel);
        // The serialized ForwardPacket adds one packet id and one compression-prefix byte.
        if (compressed.length + 2 <= maxFrameBytes) {
            byte[] payload = new byte[compressed.length + 1];
            payload[0] = prefix;
            System.arraycopy(compressed, 0, payload, 1, compressed.length);
            output.accept(payload);
            return;
        }

        if (end - start == 1) {
            throw new IllegalArgumentException("One outgoing Bedrock packet exceeds the Transport frame limit");
        }
        int middle = start + (end - start) / 2;
        encode(packets, start, middle, compression, compressionLevel, maxFrameBytes, output);
        encode(packets, middle, end, compression, compressionLevel, maxFrameBytes, output);
    }

    private static int unsignedVarIntSize(int value) {
        int size = 1;
        while ((value & ~0x7f) != 0) {
            value >>>= 7;
            size++;
        }
        return size;
    }
}
