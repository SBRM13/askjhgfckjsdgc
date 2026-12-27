package net.gta5phone;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.PersistentState;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * World-level PersistentState storing:
 * 1) Each player's saved Los Santos Customs car customization (primary, secondary, emblem)
 * 2) All spawned Los Santos Customs garage instances (origin, facing direction)
 */
public class CarCustomizationStorage extends PersistentState {
    private static final String DATA_NAME = "gta5phone_lsc_data";

    public record GarageData(String dimensionId, BlockPos doorCenter, int dirX, int dirZ) {
        /** Unit vector pointing INTO the garage from the door. */
        public BlockPos insideSpot(int depth) {
            return doorCenter.add(dirX * depth, 0, dirZ * depth);
        }

        /** Unit vector pointing OUTSIDE the garage from the door. */
        public BlockPos outsideSpot(int dist) {
            return doorCenter.add(-dirX * dist, 0, -dirZ * dist);
        }

        public float insideYaw() {
            // Minecraft yaw: +Z = 0, -X = 90, -Z = 180, +X = -90
            return (float) Math.toDegrees(Math.atan2(-dirX, dirZ));
        }

        public float outsideYaw() {
            return (float) Math.toDegrees(Math.atan2(dirX, -dirZ));
        }

        public int rightX() {
            return -dirZ;
        }

        public int rightZ() {
            return dirX;
        }
    }

    private final Map<UUID, RaceTrackManager.CarConfig> savedConfigs = new HashMap<>();
    private final List<GarageData> garages = new ArrayList<>();

    public CarCustomizationStorage() {
    }

    public static Type<CarCustomizationStorage> getPersistentStateType() {
        return new Type<>(
                CarCustomizationStorage::new,
                CarCustomizationStorage::fromNbt,
                null
        );
    }

    public static CarCustomizationStorage get(MinecraftServer server) {
        if (server == null) {
            return new CarCustomizationStorage();
        }
        ServerWorld overworld = server.getWorld(World.OVERWORLD);
        if (overworld == null) {
            overworld = server.getOverworld();
        }
        return overworld.getPersistentStateManager().getOrCreate(getPersistentStateType(), DATA_NAME);
    }

    public static CarCustomizationStorage fromNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        CarCustomizationStorage storage = new CarCustomizationStorage();
        if (nbt.contains("SavedConfigs", NbtElement.LIST_TYPE)) {
            NbtList list = nbt.getList("SavedConfigs", NbtElement.COMPOUND_TYPE);
            for (int i = 0; i < list.size(); i++) {
                NbtCompound c = list.getCompound(i);
                if (c.containsUuid("Uuid")) {
                    UUID uuid = c.getUuid("Uuid");
                    int p = c.getInt("Primary");
                    int s = c.getInt("Secondary");
                    int e = c.getInt("Emblem");
                    storage.savedConfigs.put(uuid, new RaceTrackManager.CarConfig(p, s, e).normalized());
                }
            }
        }
        if (nbt.contains("Garages", NbtElement.LIST_TYPE)) {
            NbtList list = nbt.getList("Garages", NbtElement.COMPOUND_TYPE);
            for (int i = 0; i < list.size(); i++) {
                NbtCompound g = list.getCompound(i);
                String dim = g.getString("Dim");
                int x = g.getInt("X");
                int y = g.getInt("Y");
                int z = g.getInt("Z");
                int dx = g.getInt("DirX");
                int dz = g.getInt("DirZ");
                if (dx == 0 && dz == 0) {
                    dz = 1;
                }
                storage.garages.add(new GarageData(dim, new BlockPos(x, y, z), dx, dz));
            }
        }
        return storage;
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        NbtList cfgList = new NbtList();
        for (Map.Entry<UUID, RaceTrackManager.CarConfig> entry : savedConfigs.entrySet()) {
            RaceTrackManager.CarConfig cfg = entry.getValue().normalized();
            NbtCompound c = new NbtCompound();
            c.putUuid("Uuid", entry.getKey());
            c.putInt("Primary", cfg.primaryColor());
            c.putInt("Secondary", cfg.secondaryColor());
            c.putInt("Emblem", cfg.emblemId());
            cfgList.add(c);
        }
        nbt.put("SavedConfigs", cfgList);

        NbtList garList = new NbtList();
        for (GarageData g : garages) {
            NbtCompound c = new NbtCompound();
            c.putString("Dim", g.dimensionId());
            c.putInt("X", g.doorCenter().getX());
            c.putInt("Y", g.doorCenter().getY());
            c.putInt("Z", g.doorCenter().getZ());
            c.putInt("DirX", g.dirX());
            c.putInt("DirZ", g.dirZ());
            garList.add(c);
        }
        nbt.put("Garages", garList);
        return nbt;
    }

    public RaceTrackManager.CarConfig getConfig(UUID uuid) {
        if (uuid != null && savedConfigs.containsKey(uuid)) {
            return savedConfigs.get(uuid).normalized();
        }
        return RaceTrackManager.getPlayerCarConfig(uuid);
    }

    public boolean hasSavedConfig(UUID uuid) {
        return uuid != null && savedConfigs.containsKey(uuid);
    }

    public void setConfig(UUID uuid, RaceTrackManager.CarConfig config) {
        if (uuid == null || config == null) {
            return;
        }
        RaceTrackManager.CarConfig safe = config.normalized();
        savedConfigs.put(uuid, safe);
        RaceTrackManager.setPlayerCarConfig(uuid, safe.primaryColor(), safe.secondaryColor(), safe.emblemId());
        markDirty();
    }

    public List<GarageData> getGarages() {
        return garages;
    }

    public void addGarage(GarageData garage) {
        if (garage == null) {
            return;
        }
        // Replace any overlapping garage centered within 8 blocks
        garages.removeIf(g -> g.dimensionId().equals(garage.dimensionId())
                && g.doorCenter().isWithinDistance(garage.doorCenter(), 8.0));
        garages.add(garage);
        markDirty();
    }
}
