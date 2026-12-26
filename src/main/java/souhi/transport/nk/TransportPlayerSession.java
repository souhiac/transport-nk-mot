package souhi.transport.nk;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.network.CompressionProvider;
import cn.nukkit.network.protocol.BatchPacket;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.NetworkSettingsPacket;
import cn.nukkit.network.protocol.ResourcePackClientResponsePacket;
import cn.nukkit.network.protocol.ResourcePackStackPacket;
import cn.nukkit.network.protocol.ResourcePacksInfoPacket;
import cn.nukkit.network.session.NetworkPlayerSession;
import cn.nukkit.network.session.login.NetworkSessionState;
import com.google.common.base.Preconditions;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.util.internal.PlatformDependent;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import souhi.transport.nk.protocol.DisconnectPacket;

/**
 * Nukkit session for one Transport TCP channel. Lifecycle, queues and batching follow
 * NetherNetPlayerSession; the wire payload is always "compression prefix + compressed batch".
 */
public final class TransportPlayerSession extends SimpleChannelInboundHandler<ByteBuf> implements NetworkPlayerSession {
    private static final int MAX_INBOUND_PACKETS = 2048;
    private static final int MAX_INBOUND_BYTES = 16 * 1024 * 1024;
    private static final int MAX_PACKETS_PER_TICK = 128;

    private final TransportInterface source;
    private final Channel channel;
    // MOT advances this state as it processes network settings, login and resource packs.
    // The interface default returns null, leaving the player in the CONNECTED phase.
    private final NetworkSessionState state = new NetworkSessionState();

    private final Queue<DataPacket> inbound = new ArrayDeque<>();
    private int inboundBytes;
    private final Queue<DataPacket> outbound = PlatformDependent.newMpscQueue();

    private volatile Player player;
    private volatile InetSocketAddress address;
    private volatile String disconnectReason;
    private volatile CompressionProvider compression = CompressionProvider.NONE;
    /** Set once the resource-pack stack has been sent: only then do client batches mean anything. */
    private volatile boolean ready;
    private ScheduledFuture<?> loginTimeout;

    TransportPlayerSession(TransportInterface source, Channel channel) {
        this.source = source;
        this.channel = channel;
    }

    Channel channel() { return this.channel; }
    InetSocketAddress address() { return this.address; }
    void setAddress(InetSocketAddress address) { this.address = address; }
    String getDisconnectReason() { return this.disconnectReason; }

    @Override
    public NetworkSessionState getState() {
        return this.state;
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        this.stopReceiving("Channel Inactive");
        this.cancelLoginTimeout();
        this.outbound.clear();
        ctx.fireChannelInactive();
    }

    void beginLoginTimeout(int seconds) {
        this.loginTimeout = this.channel.eventLoop().schedule(() -> {
            if (!this.ready && this.channel.isActive()) {
                this.disconnect(this.loginTimeoutReason());
            }
        }, seconds, TimeUnit.SECONDS);
    }

    String loginTimeoutReason() {
        return this.state.getLogin().isAwaitingEncryptionHandshake()
            ? "Timed out waiting for the MOT Bedrock encryption handshake"
            : "Timed out waiting for the MOT login and resource-pack exchange";
    }

    private void cancelLoginTimeout() {
        if (this.loginTimeout != null) {
            this.loginTimeout.cancel(false);
            this.loginTimeout = null;
        }
    }

    @Override
    public void disconnect(String reason) {
        if (!this.stopReceiving(reason)) {
            return;
        }

        this.channel.eventLoop().execute(() -> {
            this.networkTick();
            if (this.channel.isActive()) {
                String message = reason == null ? "Disconnected" : reason.substring(0, Math.min(reason.length(), 512));
                this.channel.writeAndFlush(new DisconnectPacket(message))
                    .addListener(ChannelFutureListener.CLOSE);
            }
        });
    }

    @Override
    public void sendPacket(DataPacket packet) {
        if (!this.channel.isActive()) {
            return;
        }

        this.outbound.offer(packet);
    }

    @Override
    public void sendImmediatePacket(DataPacket packet, Runnable callback, ImmediatePacketMode mode) {
        if (!this.channel.isActive()) {
            return;
        }

        if (packet instanceof NetworkSettingsPacket) {
            // Compression is negotiated by the proxy, never by the client: run the callback, send nothing.
            callback.run();
            return;
        }

        this.sendPacket(packet);
        this.channel.eventLoop().execute(() -> {
            this.networkTick();
            callback.run();
        });
    }

    @Override
    public void flush() {
        if (!this.channel.isActive()) {
            return;
        }

        this.channel.eventLoop().execute(this::networkTick);
    }

    private void networkTick() {
        if (!this.channel.isActive()) {
            return;
        }

        try {
            List<DataPacket> toBatch = new ObjectArrayList<>();
            List<DataPacket> synthetic = new ObjectArrayList<>();
            DataPacket packet;
            while ((packet = this.outbound.poll()) != null) {
                if (!(packet instanceof BatchPacket)) {
                    packet.tryEncode();
                }

                if (packet instanceof BatchPacket) {
                    if (!toBatch.isEmpty()) {
                        this.sendPackets(toBatch);
                        toBatch.clear();
                    }

                    // Nukkit pre-compresses BatchPacket with the server codec, independently of negotiation.
                    CompressionProvider codec = Server.getInstance().useSnappy
                        ? CompressionProvider.SNAPPY : CompressionProvider.ZLIB_RAW;
                    this.write(codec.getPrefix(), ((BatchPacket) packet).payload);
                } else {
                    toBatch.add(packet);
                    // The proxy already ran the client's resource-pack exchange: answer on its behalf.
                    if (packet instanceof ResourcePacksInfoPacket) {
                        synthetic.add(resourcePackResponse(ResourcePackClientResponsePacket.STATUS_HAVE_ALL_PACKS));
                    } else if (packet instanceof ResourcePackStackPacket) {
                        synthetic.add(resourcePackResponse(ResourcePackClientResponsePacket.STATUS_COMPLETED));
                        this.ready = true;
                        this.cancelLoginTimeout();
                    }
                }
            }

            if (!toBatch.isEmpty()) {
                this.sendPackets(toBatch);
            }
            if (!synthetic.isEmpty() && !this.offerInbound(synthetic)) {
                this.disconnect("Too much queued input");
            }
        } catch (Throwable e) {
            this.source.logError("Failed to tick Transport session for " + this.address, e);
            this.outbound.clear();
            this.disconnect("Failed to encode or compress an outgoing packet");
        }
    }

    private static ResourcePackClientResponsePacket resourcePackResponse(byte status) {
        ResourcePackClientResponsePacket response = new ResourcePackClientResponsePacket();
        response.responseStatus = status;
        response.setBuffer(new byte[0]);
        return response;
    }

    /** Called on the Nukkit tick thread by TransportInterface once the Player exists. */
    void serverTick() {
        for (int i = 0; i < MAX_PACKETS_PER_TICK; i++) {
            DataPacket packet = this.pollInbound();
            if (packet == null) {
                return;
            }
            try {
                this.player.handleDataPacket(packet);
            } catch (Throwable e) {
                this.source.logError("An error occurred whilst handling " + packet.getClass().getSimpleName()
                    + " for " + this.player.getName(), e);
            }
        }
    }

    private void sendPackets(Collection<DataPacket> packets) throws Exception {
        List<byte[]> encoded = new ObjectArrayList<>(packets.size());
        for (DataPacket packet : packets) {
            if (packet instanceof BatchPacket) {
                throw new IllegalArgumentException("Cannot batch BatchPacket");
            }
            if (!packet.isEncoded) {
                throw new IllegalStateException("Packet should have already been encoded");
            }
            encoded.add(packet.getBuffer());
        }
        CompressionProvider current = this.compression;
        TransportBatchEncoder.encode(encoded, current, Server.getInstance().networkCompressionLevel,
            this.source.maxFrameBytes(), this::write);
    }

    private void write(byte prefix, byte[] compressedPayload) {
        if (compressedPayload.length + 2 > this.source.maxFrameBytes()) {
            throw new IllegalArgumentException("Outgoing Bedrock batch exceeds the Transport frame limit");
        }
        // Ownership passes to the pipeline: ProxyFrameCodec retains a slice and releases this buffer.
        ByteBuf payload = this.channel.alloc().buffer(1 + compressedPayload.length);
        payload.writeByte(prefix);
        payload.writeBytes(compressedPayload);
        this.channel.writeAndFlush(payload).addListener(ChannelFutureListener.CLOSE_ON_FAILURE);
    }

    @Override
    public void setCompression(CompressionProvider compression) {
        Preconditions.checkNotNull(compression, "compression");
        this.compression = compression;
    }

    @Override
    public void setCompressionOut(CompressionProvider compression) {
        this.setCompression(compression);
    }

    @Override
    public CompressionProvider getCompression() {
        return this.compression;
    }

    void setPlayer(Player player) {
        Preconditions.checkArgument(this.player == null && player != null);
        this.player = player;
    }

    @Override
    public Player getPlayer() {
        return this.player;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext context, ByteBuf buffer) {
        if (this.disconnectReason != null || !this.ready) {
            return;
        }

        try {
            if (buffer.readableBytes() < 2 || buffer.readableBytes() > MAX_INBOUND_BYTES) {
                throw new ProtocolException("Invalid batch size");
            }

            Player currentPlayer = this.player;
            if (currentPlayer == null) {
                throw new ProtocolException("Received a batch before the player session was created");
            }
            CompressionProvider batchCompression = CompressionProvider.byPrefix(buffer.readByte(), currentPlayer.protocol);
            byte[] payload = new byte[buffer.readableBytes()];
            buffer.readBytes(payload);
            List<DataPacket> packets = new ObjectArrayList<>();
            if (!this.source.getNetwork().processBatch(payload, packets, batchCompression, currentPlayer.protocol, currentPlayer)) {
                throw new ProtocolException("Nukkit-MOT rejected the Bedrock batch");
            }
            if (!this.offerInbound(packets)) {
                this.disconnect("Too much queued input");
            }
        } catch (Exception e) {
            this.disconnect("Sent malformed packet");
            this.source.logDebug("Unable to process batch packet from " + this.address, e);
        }
    }

    /** Queues the synthetic login (network settings request + login) ahead of any client packet. */
    boolean queueLogin(List<DataPacket> packets) {
        return this.offerInbound(packets);
    }

    private synchronized boolean offerInbound(List<DataPacket> packets) {
        if (this.disconnectReason != null || packets.size() > MAX_INBOUND_PACKETS - this.inbound.size()) {
            return false;
        }

        int remaining = MAX_INBOUND_BYTES - this.inboundBytes;
        for (DataPacket packet : packets) {
            remaining -= packet.getCount();
            if (remaining < 0) {
                return false;
            }
        }

        this.inbound.addAll(packets);
        this.inboundBytes = MAX_INBOUND_BYTES - remaining;
        return true;
    }

    private synchronized DataPacket pollInbound() {
        DataPacket packet = this.inbound.poll();
        if (packet != null) {
            this.inboundBytes -= packet.getCount();
        }
        return packet;
    }

    private synchronized boolean stopReceiving(String reason) {
        if (this.disconnectReason != null) {
            return false;
        }

        this.disconnectReason = reason;
        this.inbound.clear();
        this.inboundBytes = 0;
        return true;
    }
}
