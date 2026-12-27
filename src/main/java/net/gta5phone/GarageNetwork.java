package net.gta5phone;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S and S2C CustomPayload definitions for Los Santos Customs garage
 * enter/exit animations, live car preview updates, and persistent customization sync.
 */
public final class GarageNetwork {
    private static boolean registered = false;

    private GarageNetwork() {
    }

    public static void registerPayloads() {
        if (registered) {
            return;
        }
        registered = true;

        // C2S
        PayloadTypeRegistry.playC2S().register(GaragePreviewConfigPayload.ID, GaragePreviewConfigPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(GarageSaveAndExitPayload.ID, GarageSaveAndExitPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(GarageCancelExitPayload.ID, GarageCancelExitPayload.CODEC);

        // S2C
        PayloadTypeRegistry.playS2C().register(SyncSavedCarConfigPayload.ID, SyncSavedCarConfigPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(GarageStatePayload.ID, GarageStatePayload.CODEC);
    }

    // ==================== C2S PAYLOADS ====================

    public record GaragePreviewConfigPayload(int primaryColor, int secondaryColor, int emblemId) implements CustomPayload {
        public static final Id<GaragePreviewConfigPayload> ID =
                new Id<>(Identifier.of(Gta5PhoneMod.MOD_ID, "lsc_preview_config"));
        public static final PacketCodec<RegistryByteBuf, GaragePreviewConfigPayload> CODEC = PacketCodec.of(
                (v, buf) -> {
                    buf.writeVarInt(v.primaryColor());
                    buf.writeVarInt(v.secondaryColor());
                    buf.writeVarInt(v.emblemId());
                },
                buf -> new GaragePreviewConfigPayload(buf.readVarInt(), buf.readVarInt(), buf.readVarInt())
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    public record GarageSaveAndExitPayload(int primaryColor, int secondaryColor, int emblemId) implements CustomPayload {
        public static final Id<GarageSaveAndExitPayload> ID =
                new Id<>(Identifier.of(Gta5PhoneMod.MOD_ID, "lsc_save_exit"));
        public static final PacketCodec<RegistryByteBuf, GarageSaveAndExitPayload> CODEC = PacketCodec.of(
                (v, buf) -> {
                    buf.writeVarInt(v.primaryColor());
                    buf.writeVarInt(v.secondaryColor());
                    buf.writeVarInt(v.emblemId());
                },
                buf -> new GarageSaveAndExitPayload(buf.readVarInt(), buf.readVarInt(), buf.readVarInt())
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    public record GarageCancelExitPayload() implements CustomPayload {
        public static final GarageCancelExitPayload INSTANCE = new GarageCancelExitPayload();
        public static final Id<GarageCancelExitPayload> ID =
                new Id<>(Identifier.of(Gta5PhoneMod.MOD_ID, "lsc_cancel_exit"));
        public static final PacketCodec<RegistryByteBuf, GarageCancelExitPayload> CODEC = PacketCodec.unit(INSTANCE);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    // ==================== S2C PAYLOADS ====================

    public record SyncSavedCarConfigPayload(int primaryColor, int secondaryColor, int emblemId) implements CustomPayload {
        public static final Id<SyncSavedCarConfigPayload> ID =
                new Id<>(Identifier.of(Gta5PhoneMod.MOD_ID, "lsc_sync_saved_config"));
        public static final PacketCodec<RegistryByteBuf, SyncSavedCarConfigPayload> CODEC = PacketCodec.of(
                (v, buf) -> {
                    buf.writeVarInt(v.primaryColor());
                    buf.writeVarInt(v.secondaryColor());
                    buf.writeVarInt(v.emblemId());
                },
                buf -> new SyncSavedCarConfigPayload(buf.readVarInt(), buf.readVarInt(), buf.readVarInt())
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /**
     * phase: 0 = inactive/done, 1 = entering animation, 2 = tuning UI open, 3 = exiting animation
     */
    public record GarageStatePayload(
            int phase,
            double spotX, double spotY, double spotZ,
            float carYaw,
            int dirX, int dirZ,
            int primaryColor, int secondaryColor, int emblemId
    ) implements CustomPayload {
        public static final Id<GarageStatePayload> ID =
                new Id<>(Identifier.of(Gta5PhoneMod.MOD_ID, "lsc_state"));
        public static final PacketCodec<RegistryByteBuf, GarageStatePayload> CODEC = PacketCodec.of(
                (v, buf) -> {
                    buf.writeVarInt(v.phase());
                    buf.writeDouble(v.spotX());
                    buf.writeDouble(v.spotY());
                    buf.writeDouble(v.spotZ());
                    buf.writeFloat(v.carYaw());
                    buf.writeVarInt(v.dirX());
                    buf.writeVarInt(v.dirZ());
                    buf.writeVarInt(v.primaryColor());
                    buf.writeVarInt(v.secondaryColor());
                    buf.writeVarInt(v.emblemId());
                },
                buf -> new GarageStatePayload(
                        buf.readVarInt(),
                        buf.readDouble(), buf.readDouble(), buf.readDouble(),
                        buf.readFloat(),
                        buf.readVarInt(), buf.readVarInt(),
                        buf.readVarInt(), buf.readVarInt(), buf.readVarInt()
                )
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }
}
