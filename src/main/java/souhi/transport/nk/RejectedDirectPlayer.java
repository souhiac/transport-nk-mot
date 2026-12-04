package souhi.transport.nk;

import cn.nukkit.Player;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.protocol.DataPacket;
import java.net.InetSocketAddress;

/** Closes native player sessions while allowing MOT's RakNet Query handling to stay available. */
public final class RejectedDirectPlayer extends Player {
    public RejectedDirectPlayer(SourceInterface source, Long clientId, InetSocketAddress address) {
        super(source, clientId, address);
    }

    @Override
    public void handleDataPacket(DataPacket packet) {
        this.close("", "Connect through WaterdogPE.");
    }
}
