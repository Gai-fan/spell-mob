package spellmob.network;

import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import spellmob.SpellMob;

/** Identifies clients that can render SpellMob's bundled font. */
public final class SpellMobNetwork {
    private SpellMobNetwork() {
    }

    public record Presence() implements CustomPacketPayload {
        public static final Type<Presence> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(SpellMob.MOD_ID, "presence"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Presence> STREAM_CODEC = StreamCodec.unit(new Presence());

        @Override
        public Type<Presence> type() {
            return TYPE;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToClient(Presence.TYPE, Presence.STREAM_CODEC, (payload, context) -> {});
    }

    public static boolean clientHasMod(ServerPlayer player) {
        if (player == null || player.connection == null) {
            return false;
        }
        Connection connection = player.connection.getConnection();
        return connection != null && NetworkRegistry.hasChannel(connection, ConnectionProtocol.PLAY, Presence.TYPE.id());
    }
}
