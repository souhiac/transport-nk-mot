package souhi.transport.nk;

import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import io.netty.util.AttributeKey;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import souhi.transport.nk.protocol.LoginPacket;
import souhi.transport.nk.security.EncryptionContext;
import souhi.transport.nk.security.TransportHandshake;

/** Per-channel glue between the Transport codecs and the Nukkit session/interface. */
public final class TransportConnection {
    static final AttributeKey<TransportConnection> ATTRIBUTE = AttributeKey.valueOf("souhi.transport.nk.connection");

    private final TransportPlugin plugin;
    private final TransportInterface network;
    private final TransportConfig config;
    private final TransportPlayerSession session;
    private final EncryptionContext encryption;

    TransportConnection(TransportPlugin plugin, TransportInterface network, TransportConfig config, TransportPlayerSession session) {
        this.plugin = plugin;
        this.network = network;
        this.config = config;
        this.session = session;
        this.encryption = new EncryptionContext(new TransportHandshake(config.secretKey));
    }

    public EncryptionContext encryption() { return this.encryption; }
    public int handshakeTimeoutSeconds() { return this.config.handshakeTimeoutSeconds; }
    public void logTransportEvent(String message) { this.plugin.getLogger().info(message); }
    public void logTransportError(String message, Throwable cause) { this.plugin.getLogger().error(message, cause); }

    /** Validates the proxy-vouched identity and hands the session to the Nukkit tick; throws to close. */
    public void beginLogin(LoginPacket login) {
        if (!this.network.isAccepting()) {
            throw new IllegalStateException("Nukkit is not accepting connections");
        }
        if (!this.plugin.getServer().useWaterdog || !this.plugin.getServer().xboxAuth) {
            throw new IllegalStateException("Nukkit-MOT Waterdog authentication is not enabled");
        }
        if (!ProtocolInfo.SUPPORTED_PROTOCOLS.contains(login.getProtocol())) {
            throw new IllegalArgumentException("Unsupported Bedrock protocol " + login.getProtocol());
        }
        if (login.getXuid().isBlank() || login.getXuid().length() > 20 || !login.getXuid().matches("[0-9]+")) {
            throw new IllegalArgumentException("Invalid forwarded XUID");
        }
        if (login.getUsername().isBlank() || login.getUsername().length() > 32 || login.getUsername().chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid forwarded username");
        }
        InetSocketAddress address = parseAddress(login.getIp(), login.getPort());
        if (this.network.isBlocked(address)) {
            throw new IllegalArgumentException("Forwarded address is blocked");
        }

        List<DataPacket> packets = List.of(
            TransportInterface.requestNetworkSettings(login.getProtocol()),
            ForwardedLoginFactory.create(login));
        this.network.admit(this.session, address, packets);
        this.logTransportEvent("Transport login validated for " + login.getUsername() + " from " + address);
    }

    private static InetSocketAddress parseAddress(String ip, int port) {
        if (ip == null || ip.isBlank() || ip.length() > 64 || port < 1 || port > 65535) {
            throw new IllegalArgumentException("Invalid forwarded IP address");
        }
        try {
            return new InetSocketAddress(parseNumericAddress(ip), port);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid forwarded IP address", exception);
        }
    }

    private static InetAddress parseNumericAddress(String ip) throws Exception {
        if (ip.indexOf(':') >= 0) {
            if (!ip.matches("[0-9a-fA-F:.]+")) {
                throw new IllegalArgumentException("Invalid IPv6 address");
            }
            return InetAddress.getByName(ip);
        }

        String[] parts = ip.split("\\.", -1);
        if (parts.length != 4) {
            throw new IllegalArgumentException("Invalid IPv4 address");
        }
        byte[] address = new byte[4];
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].matches("[0-9]{1,3}")) {
                throw new IllegalArgumentException("Invalid IPv4 address");
            }
            int octet = Integer.parseInt(parts[i]);
            if (octet > 255) {
                throw new IllegalArgumentException("Invalid IPv4 address");
            }
            address[i] = (byte) octet;
        }
        return InetAddress.getByAddress(address);
    }
}
