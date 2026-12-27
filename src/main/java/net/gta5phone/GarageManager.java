package net.gta5phone;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.enums.SlabType;
import net.minecraft.entity.Entity;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server-authoritative Los Santos Customs garage system:
 * - Commands /lsc and /garage build a detailed GTA 5-style auto shop from real Minecraft blocks
 * - Sliding automatic roll-up door opens smoothly when a Panto/Duo approaches
 * - Automatic drive-in animation -> locks behind car -> opens customization UI -> Save -> drive-out animation
 * - Persists each player's saved customization via CarCustomizationStorage
 */
public final class GarageManager {
    private static final int HALF_WIDTH = 6;     // total width = 13 blocks
    private static final int DEPTH = 14;         // total depth = 15 blocks (0..14)
    private static final int HEIGHT = 7;         // interior ceiling at y + 6, roof at y + 6
    private static final int DOOR_HALF_W = 2;    // 5-block wide opening (-2..+2)
    private static final int DOOR_H = 4;         // 4-block high opening (y+1..y+4)
    private static final int SPOT_DEPTH = 7;     // tuning spot inside the garage

    private static final int ENTER_TICKS = 34;   // ~1.7s smooth drive-in
    private static final int EXIT_TICKS = 34;    // ~1.7s smooth drive-out

    private enum SessionPhase {
        ENTERING,
        TUNING,
        EXITING
    }

    private static final class GarageSession {
        final UUID playerId;
        final UUID carId;
        final CarCustomizationStorage.GarageData garage;
        final ServerWorld world;
        final RaceTrackManager.CarConfig originalConfig;
        RaceTrackManager.CarConfig currentConfig;
        SessionPhase phase;
        int tick;
        Vec3d startPos;
        Vec3d targetPos;
        float carYaw;

        GarageSession(UUID playerId, UUID carId, CarCustomizationStorage.GarageData garage, ServerWorld world,
                      RaceTrackManager.CarConfig originalConfig, Vec3d startPos, Vec3d targetPos, float carYaw) {
            this.playerId = playerId;
            this.carId = carId;
            this.garage = garage;
            this.world = world;
            this.originalConfig = originalConfig;
            this.currentConfig = originalConfig;
            this.phase = SessionPhase.ENTERING;
            this.tick = 0;
            this.startPos = startPos;
            this.targetPos = targetPos;
            this.carYaw = carYaw;
        }
    }

    // Current door openness level (0 = fully closed, DOOR_H = fully open) keyed by doorCenter.asLong()
    private static final Map<String, Integer> DOOR_OPEN_LEVEL = new HashMap<>();
    private static final Map<String, Integer> DOOR_COOLDOWN = new HashMap<>();
    private static final Map<UUID, GarageSession> ACTIVE_SESSIONS = new HashMap<>();
    private static final Map<UUID, Integer> REENTER_COOLDOWN = new HashMap<>();

    private GarageManager() {
    }

    public static void register() {
        GarageNetwork.registerPayloads();

        // /lsc and /garage commands
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(CommandManager.literal("lsc")
                    .executes(ctx -> {
                        ServerPlayerEntity player = ctx.getSource().getPlayer();
                        if (player != null) {
                            spawnGarageInFrontOf(player);
                        }
                        return 1;
                    }));
            dispatcher.register(CommandManager.literal("garage")
                    .executes(ctx -> {
                        ServerPlayerEntity player = ctx.getSource().getPlayer();
                        if (player != null) {
                            spawnGarageInFrontOf(player);
                        }
                        return 1;
                    }));
        });

        // Sync saved customization to client on join
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayerEntity player = handler.getPlayer();
            if (player != null) {
                server.execute(() -> syncSavedConfigToClient(server, player));
            }
        });

        // C2S: live preview update inside tuning menu
        ServerPlayNetworking.registerGlobalReceiver(GarageNetwork.GaragePreviewConfigPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> {
                    ServerPlayerEntity player = ctx.player();
                    GarageSession session = ACTIVE_SESSIONS.get(player.getUuid());
                    if (session != null && session.phase == SessionPhase.TUNING) {
                        RaceTrackManager.CarConfig cfg = new RaceTrackManager.CarConfig(
                                payload.primaryColor(), payload.secondaryColor(), payload.emblemId()
                        ).normalized();
                        session.currentConfig = cfg;
                        Entity car = session.world.getEntity(session.carId);
                        if (car != null && !car.isRemoved()) {
                            RaceTrackManager.applyCarConfigSafely(car, cfg);
                        }
                    }
                }));

        // C2S: Save button pressed -> persist & drive out
        ServerPlayNetworking.registerGlobalReceiver(GarageNetwork.GarageSaveAndExitPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> {
                    ServerPlayerEntity player = ctx.player();
                    MinecraftServer server = ctx.server();
                    RaceTrackManager.CarConfig cfg = new RaceTrackManager.CarConfig(
                            payload.primaryColor(), payload.secondaryColor(), payload.emblemId()
                    ).normalized();

                    // Persist globally
                    CarCustomizationStorage storage = CarCustomizationStorage.get(server);
                    storage.setConfig(player.getUuid(), cfg);
                    syncSavedConfigToClient(server, player);

                    GarageSession session = ACTIVE_SESSIONS.get(player.getUuid());
                    if (session != null) {
                        session.currentConfig = cfg;
                        Entity car = session.world.getEntity(session.carId);
                        if (car != null && !car.isRemoved()) {
                            RaceTrackManager.applyCarConfigSafely(car, cfg);
                        }
                        beginExit(session, player);
                        player.sendMessage(Text.literal("§6[LSC] §aТюнинг сохранён!"), true);
                    }
                }));

        // C2S: Cancel/Esc -> restore original config & drive out
        ServerPlayNetworking.registerGlobalReceiver(GarageNetwork.GarageCancelExitPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> {
                    ServerPlayerEntity player = ctx.player();
                    GarageSession session = ACTIVE_SESSIONS.get(player.getUuid());
                    if (session != null) {
                        session.currentConfig = session.originalConfig;
                        Entity car = session.world.getEntity(session.carId);
                        if (car != null && !car.isRemoved()) {
                            RaceTrackManager.applyCarConfigSafely(car, session.originalConfig);
                        }
                        beginExit(session, player);
                    }
                }));
    }

    public static void syncSavedConfigToClient(MinecraftServer server, ServerPlayerEntity player) {
        if (server == null || player == null) {
            return;
        }
        CarCustomizationStorage storage = CarCustomizationStorage.get(server);
        RaceTrackManager.CarConfig cfg = storage.getConfig(player.getUuid());
        RaceTrackManager.setPlayerCarConfig(player.getUuid(), cfg.primaryColor(), cfg.secondaryColor(), cfg.emblemId());
        try {
            ServerPlayNetworking.send(player, new GarageNetwork.SyncSavedCarConfigPayload(
                    cfg.primaryColor(), cfg.secondaryColor(), cfg.emblemId()
            ));
        } catch (Throwable ignored) {
        }
    }

    public static RaceTrackManager.CarConfig getSavedConfig(MinecraftServer server, UUID playerId) {
        if (server != null && playerId != null) {
            return CarCustomizationStorage.get(server).getConfig(playerId);
        }
        return RaceTrackManager.getPlayerCarConfig(playerId);
    }

    public static boolean isProtected(ServerWorld world, BlockPos pos) {
        if (world == null || pos == null) {
            return false;
        }
        String dimId = world.getRegistryKey().getValue().toString();
        CarCustomizationStorage storage = CarCustomizationStorage.get(world.getServer());
        for (CarCustomizationStorage.GarageData g : storage.getGarages()) {
            if (!g.dimensionId().equals(dimId)) {
                continue;
            }
            int relX = pos.getX() - g.doorCenter().getX();
            int relZ = pos.getZ() - g.doorCenter().getZ();
            int depth = relX * g.dirX() + relZ * g.dirZ();
            int side = relX * g.rightX() + relZ * g.rightZ();
            int dy = pos.getY() - g.doorCenter().getY();
            if (depth >= -1 && depth <= DEPTH && Math.abs(side) <= HALF_WIDTH && dy >= 0 && dy <= HEIGHT + 1) {
                return true;
            }
        }
        return false;
    }

    public static boolean isPlayerInGarage(UUID playerId) {
        return playerId != null && ACTIVE_SESSIONS.containsKey(playerId);
    }

    public static boolean isCarEntity(Entity entity) {
        if (entity == null) {
            return false;
        }
        String id = Registries.ENTITY_TYPE.getId(entity.getType()).toString();
        return id.equals("benefactor:panto") || id.equals("pico:duo");
    }

    public static void spawnGarageInFrontOf(ServerPlayerEntity player) {
        ServerWorld world = player.getServerWorld();
        Direction facing = player.getHorizontalFacing();
        int dirX = facing.getOffsetX();
        int dirZ = facing.getOffsetZ();

        // Place entrance ~8 blocks in front of the player
        BlockPos doorCenter = player.getBlockPos().offset(facing, 8);
        String dimId = world.getRegistryKey().getValue().toString();
        CarCustomizationStorage.GarageData garage = new CarCustomizationStorage.GarageData(dimId, doorCenter, dirX, dirZ);

        buildGarageStructure(world, garage);
        CarCustomizationStorage.get(player.getServer()).addGarage(garage);

        String key = garageKey(garage);
        DOOR_OPEN_LEVEL.put(key, 0);
        DOOR_COOLDOWN.put(key, 0);
        setDoorBlocks(world, garage, 0);

        player.sendMessage(Text.literal("§6[Los Santos Customs] §fГараж построен! Подъедьте к воротам на машине."), false);
        world.playSound(null, doorCenter, SoundEvents.BLOCK_ANVIL_USE, SoundCategory.BLOCKS, 0.8f, 1.0f);
    }

    private static void buildGarageStructure(ServerWorld world, CarCustomizationStorage.GarageData g) {
        int rx = g.rightX();
        int rz = g.rightZ();
        BlockPos base = g.doorCenter();

        BlockState darkConcrete = Blocks.GRAY_CONCRETE.getDefaultState();
        BlockState lightConcrete = Blocks.LIGHT_GRAY_CONCRETE.getDefaultState();
        BlockState blackConcrete = Blocks.BLACK_CONCRETE.getDefaultState();
        BlockState yellowConcrete = Blocks.YELLOW_CONCRETE.getDefaultState();
        BlockState deepslate = Blocks.POLISHED_DEEPSLATE.getDefaultState();
        BlockState deepslateBricks = Blocks.DEEPSLATE_BRICKS.getDefaultState();
        BlockState floorMain = Blocks.POLISHED_ANDESITE.getDefaultState();
        BlockState floorTile = Blocks.SMOOTH_STONE.getDefaultState();
        BlockState glass = Blocks.LIGHT_BLUE_STAINED_GLASS.getDefaultState();
        BlockState lamp = Blocks.SEA_LANTERN.getDefaultState();
        BlockState ochre = Blocks.OCHRE_FROGLIGHT.getDefaultState();
        BlockState air = Blocks.AIR.getDefaultState();

        // Clear generous apron in front of garage & build floor + foundation
        for (int d = -5; d <= DEPTH; d++) {
            for (int s = -HALF_WIDTH; s <= HALF_WIDTH; s++) {
                // Foundation layer under floor
                BlockPos below = base.add(g.dirX() * d + rx * s, -1, g.dirZ() * d + rz * s);
                world.setBlockState(below, deepslate);

                // Floor layer (y + 0)
                BlockPos fl = base.add(g.dirX() * d + rx * s, 0, g.dirZ() * d + rz * s);
                if (d < 0) {
                    // Asphalt driveway apron
                    boolean centerLine = (s == 0 && (d % 2 == 0));
                    world.setBlockState(fl, centerLine ? yellowConcrete : blackConcrete);
                } else {
                    boolean isChecker = ((d + s) & 1) == 0;
                    boolean isBayMark = (d >= SPOT_DEPTH - 2 && d <= SPOT_DEPTH + 2 && Math.abs(s) == 2)
                            || (Math.abs(d - SPOT_DEPTH) == 2 && Math.abs(s) <= 2);
                    boolean isEntryStripe = (d == 1 && Math.abs(s) <= DOOR_HALF_W);
                    if (isEntryStripe) {
                        world.setBlockState(fl, ((s & 1) == 0) ? yellowConcrete : blackConcrete);
                    } else if (isBayMark) {
                        world.setBlockState(fl, yellowConcrete);
                    } else {
                        world.setBlockState(fl, isChecker ? floorMain : floorTile);
                    }
                }

                // Clear interior/apron air
                for (int y = 1; y <= HEIGHT + 2; y++) {
                    BlockPos p = base.add(g.dirX() * d + rx * s, y, g.dirZ() * d + rz * s);
                    world.setBlockState(p, air);
                }
            }
        }

        // Walls & roof
        for (int d = 0; d <= DEPTH; d++) {
            for (int s = -HALF_WIDTH; s <= HALF_WIDTH; s++) {
                boolean isFront = (d == 0);
                boolean isBack = (d == DEPTH);
                boolean isSide = (Math.abs(s) == HALF_WIDTH);
                boolean isCorner = (isFront || isBack) && isSide;

                for (int y = 1; y <= HEIGHT - 1; y++) {
                    BlockPos p = base.add(g.dirX() * d + rx * s, y, g.dirZ() * d + rz * s);

                    if (isCorner) {
                        world.setBlockState(p, deepslateBricks);
                    } else if (isFront) {
                        // Opening for automatic roll-up door
                        if (Math.abs(s) <= DOOR_HALF_W && y <= DOOR_H) {
                            world.setBlockState(p, air);
                        } else if (y == DOOR_H + 1 && Math.abs(s) <= DOOR_HALF_W + 1) {
                            // Classic LSC yellow/gold header bar
                            world.setBlockState(p, yellowConcrete);
                        } else if (y == 1) {
                            world.setBlockState(p, deepslate);
                        } else if (y == 5 && (Math.abs(s) == DOOR_HALF_W + 1)) {
                            world.setBlockState(p, ochre);
                        } else {
                            world.setBlockState(p, (y >= 4) ? darkConcrete : lightConcrete);
                        }
                    } else if (isBack) {
                        if (y == 1) {
                            world.setBlockState(p, deepslate);
                        } else if (y == 3 && Math.abs(s) <= 2) {
                            world.setBlockState(p, glass);
                        } else if (y == 5 && (s == -3 || s == 3)) {
                            world.setBlockState(p, lamp);
                        } else {
                            world.setBlockState(p, (y >= 4) ? darkConcrete : lightConcrete);
                        }
                    } else if (isSide) {
                        if (y == 1) {
                            world.setBlockState(p, deepslate);
                        } else if (y >= 2 && y <= 4 && d >= 4 && d <= DEPTH - 4 && d != 7) {
                            world.setBlockState(p, glass);
                        } else if (y == 5 && (d == 3 || d == 7 || d == 11)) {
                            world.setBlockState(p, lamp);
                        } else {
                            world.setBlockState(p, (y >= 4) ? darkConcrete : lightConcrete);
                        }
                    }
                }

                // Roof slab at y = HEIGHT
                BlockPos roof = base.add(g.dirX() * d + rx * s, HEIGHT, g.dirZ() * d + rz * s);
                boolean isSkylight = (d >= 5 && d <= 9 && (s == -2 || s == 0 || s == 2));
                boolean isRoofLamp = (d == 3 || d == 7 || d == 11) && (s == -3 || s == 3);
                if (isRoofLamp || (isSkylight && s == 0)) {
                    world.setBlockState(roof, lamp);
                } else if (isFront || isBack || isSide) {
                    world.setBlockState(roof, blackConcrete);
                } else {
                    world.setBlockState(roof, darkConcrete);
                }
            }
        }

        // Front Los Santos Customs marquee / parapet sign (y = HEIGHT + 1)
        for (int s = -DOOR_HALF_W - 2; s <= DOOR_HALF_W + 2; s++) {
            BlockPos signPos = base.add(rx * s, HEIGHT + 1, rz * s);
            boolean accent = (Math.abs(s) <= DOOR_HALF_W + 1);
            world.setBlockState(signPos, accent ? yellowConcrete : blackConcrete);
            if (Math.abs(s) == DOOR_HALF_W + 2) {
                world.setBlockState(signPos.down(), ochre);
            }
        }
        // Subtle front bumper pillars outside the door
        for (int side : new int[]{-DOOR_HALF_W - 1, DOOR_HALF_W + 1}) {
            BlockPos bollard = base.add(-g.dirX() + rx * side, 1, -g.dirZ() + rz * side);
            world.setBlockState(bollard, yellowConcrete);
        }

        // Interior workshop details along left/right & back walls (never blocking the car path)
        // Left workbench & tools
        setRel(world, g, 5, -HALF_WIDTH + 1, 1, Blocks.CRAFTING_TABLE.getDefaultState());
        setRel(world, g, 6, -HALF_WIDTH + 1, 1, Blocks.ANVIL.getDefaultState());
        setRel(world, g, 7, -HALF_WIDTH + 1, 1, Blocks.FURNACE.getDefaultState());
        setRel(world, g, 8, -HALF_WIDTH + 1, 1, Blocks.SMITHING_TABLE.getDefaultState());
        setRel(world, g, 9, -HALF_WIDTH + 1, 1, Blocks.BARREL.getDefaultState());
        setRel(world, g, 10, -HALF_WIDTH + 1, 1, Blocks.BARREL.getDefaultState());

        // Right tool rack & spare wheels
        setRel(world, g, 5, HALF_WIDTH - 1, 1, Blocks.BLACK_CONCRETE.getDefaultState());
        setRel(world, g, 6, HALF_WIDTH - 1, 1, Blocks.BLACK_CONCRETE.getDefaultState());
        setRel(world, g, 8, HALF_WIDTH - 1, 1, Blocks.GRINDSTONE.getDefaultState());
        setRel(world, g, 9, HALF_WIDTH - 1, 1, Blocks.CHEST.getDefaultState());
        setRel(world, g, 10, HALF_WIDTH - 1, 1, Blocks.BARREL.getDefaultState());

        // Hydraulic lift pillars near back wall
        BlockState iron = Blocks.IRON_BLOCK.getDefaultState();
        BlockState slab = Blocks.STONE_SLAB.getDefaultState().with(SlabBlock.TYPE, SlabType.BOTTOM);
        for (int s : new int[]{-3, 3}) {
            setRel(world, g, DEPTH - 2, s, 1, iron);
            setRel(world, g, DEPTH - 2, s, 2, iron);
            setRel(world, g, DEPTH - 2, s, 3, iron);
        }
        for (int s = -2; s <= 2; s++) {
            setRel(world, g, DEPTH - 2, s, 1, slab);
        }
    }

    private static void setRel(ServerWorld world, CarCustomizationStorage.GarageData g, int depth, int side, int y, BlockState state) {
        BlockPos p = g.doorCenter().add(g.dirX() * depth + g.rightX() * side, y, g.dirZ() * depth + g.rightZ() * side);
        world.setBlockState(p, state);
    }

    private static String garageKey(CarCustomizationStorage.GarageData g) {
        return g.dimensionId() + "@" + g.doorCenter().getX() + "," + g.doorCenter().getY() + "," + g.doorCenter().getZ();
    }

    private static void setDoorBlocks(ServerWorld world, CarCustomizationStorage.GarageData g, int openLevel) {
        int clamped = Math.max(0, Math.min(DOOR_H, openLevel));
        int rx = g.rightX();
        int rz = g.rightZ();
        for (int y = 1; y <= DOOR_H; y++) {
            boolean isOpenHere = y <= clamped;
            BlockState state;
            if (isOpenHere) {
                state = Blocks.AIR.getDefaultState();
            } else {
                // Roll-up shutter appearance: bottom yellow warning bar, upper dark shutter
                state = (y == clamped + 1) ? Blocks.YELLOW_CONCRETE.getDefaultState() : Blocks.GRAY_CONCRETE.getDefaultState();
            }
            for (int s = -DOOR_HALF_W; s <= DOOR_HALF_W; s++) {
                BlockPos p = g.doorCenter().add(rx * s, y, rz * s);
                if (world.getBlockState(p).getBlock() != state.getBlock()) {
                    world.setBlockState(p, state, Block.NOTIFY_ALL);
                }
            }
        }
    }

    public static void tickServer(MinecraftServer server) {
        if (server == null) {
            return;
        }
        // Decrement re-enter cooldowns
        Iterator<Map.Entry<UUID, Integer>> cdIt = REENTER_COOLDOWN.entrySet().iterator();
        while (cdIt.hasNext()) {
            Map.Entry<UUID, Integer> e = cdIt.next();
            int next = e.getValue() - 1;
            if (next <= 0) {
                cdIt.remove();
            } else {
                e.setValue(next);
            }
        }

        // Update active garage sessions (entering / tuning / exiting)
        Iterator<Map.Entry<UUID, GarageSession>> it = ACTIVE_SESSIONS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, GarageSession> entry = it.next();
            GarageSession s = entry.getValue();
            ServerPlayerEntity player = server.getPlayerManager().getPlayer(s.playerId);
            Entity car = s.world.getEntity(s.carId);
            if (player == null || car == null || car.isRemoved()) {
                if (player != null) {
                    sendState(player, 0, s);
                }
                it.remove();
                continue;
            }

            // Keep player riding the car during animation
            if (!player.hasVehicle() || player.getVehicle() != car) {
                player.startRiding(car, true);
            }
            car.setVelocity(Vec3d.ZERO);

            if (s.phase == SessionPhase.ENTERING) {
                s.tick++;
                float t = Math.min(1.0f, s.tick / (float) ENTER_TICKS);
                float eased = easeInOutCubic(t);
                Vec3d pos = lerpVec(s.startPos, s.targetPos, eased);
                car.refreshPositionAndAngles(pos.x, pos.y, pos.z, s.carYaw, 0.0f);
                car.velocityModified = true;

                if (s.tick >= ENTER_TICKS) {
                    s.phase = SessionPhase.TUNING;
                    s.tick = 0;
                    sendState(player, 2, s);
                    s.world.playSound(null, s.garage.doorCenter(), SoundEvents.BLOCK_PISTON_CONTRACT, SoundCategory.BLOCKS, 0.8f, 0.85f);
                }
            } else if (s.phase == SessionPhase.TUNING) {
                car.refreshPositionAndAngles(s.targetPos.x, s.targetPos.y, s.targetPos.z, s.carYaw, 0.0f);
            } else if (s.phase == SessionPhase.EXITING) {
                s.tick++;
                float t = Math.min(1.0f, s.tick / (float) EXIT_TICKS);
                float eased = easeInOutCubic(t);
                Vec3d pos = lerpVec(s.startPos, s.targetPos, eased);
                car.refreshPositionAndAngles(pos.x, pos.y, pos.z, s.carYaw, 0.0f);
                car.velocityModified = true;

                if (s.tick >= EXIT_TICKS) {
                    sendState(player, 0, s);
                    REENTER_COOLDOWN.put(s.playerId, 70); // ~3.5s grace before re-triggering
                    it.remove();
                }
            }
        }

        // Update automatic doors & detect cars approaching garages
        CarCustomizationStorage storage = CarCustomizationStorage.get(server);
        List<CarCustomizationStorage.GarageData> garages = storage.getGarages();
        if (garages.isEmpty()) {
            return;
        }

        for (CarCustomizationStorage.GarageData g : garages) {
            ServerWorld world = findWorld(server, g.dimensionId());
            if (world == null) {
                continue;
            }
            if (!world.isChunkLoaded(g.doorCenter())) {
                continue;
            }

            boolean shouldOpen = false;
            boolean sessionClosingDoor = false;
            for (GarageSession s : ACTIVE_SESSIONS.values()) {
                if (s.garage.equals(g)) {
                    if (s.phase == SessionPhase.TUNING) {
                        sessionClosingDoor = true;
                    } else {
                        shouldOpen = true;
                    }
                }
            }

            if (!sessionClosingDoor) {
                Box detectBox = new Box(g.doorCenter()).expand(8.0, 3.5, 8.0);
                List<Entity> nearby = world.getOtherEntities(null, detectBox, GarageManager::isCarEntity);
                for (Entity car : nearby) {
                    if (car.getFirstPassenger() instanceof ServerPlayerEntity player) {
                        shouldOpen = true;
                        // Trigger drive-in if player isn't already in a garage, not racing, and not on cooldown
                        if (!ACTIVE_SESSIONS.containsKey(player.getUuid())
                                && !REENTER_COOLDOWN.containsKey(player.getUuid())
                                && !ServerRaceManager.isPlayerRacing(player.getUuid())) {
                            double relX = car.getX() - (g.doorCenter().getX() + 0.5);
                            double relZ = car.getZ() - (g.doorCenter().getZ() + 0.5);
                            double forwardDist = relX * g.dirX() + relZ * g.dirZ();
                            double sideDist = Math.abs(relX * g.rightX() + relZ * g.rightZ());
                            // Trigger when car is right in front of the open doorway
                            if (forwardDist >= -3.8 && forwardDist <= 2.2 && sideDist <= 2.8) {
                                beginEnter(server, world, g, player, car);
                            }
                        }
                    }
                }
            }

            // Animate sliding roll-up door smoothly every 3 ticks
            String key = garageKey(g);
            int cur = DOOR_OPEN_LEVEL.getOrDefault(key, 0);
            int target = shouldOpen ? DOOR_H : 0;
            int cd = DOOR_COOLDOWN.getOrDefault(key, 0);
            if (cd > 0) {
                DOOR_COOLDOWN.put(key, cd - 1);
            } else if (cur != target) {
                int next = (cur < target) ? cur + 1 : cur - 1;
                DOOR_OPEN_LEVEL.put(key, next);
                DOOR_COOLDOWN.put(key, 3);
                setDoorBlocks(world, g, next);
                if (next == DOOR_H || next == 0) {
                    world.playSound(null, g.doorCenter(),
                            next == DOOR_H ? SoundEvents.BLOCK_PISTON_EXTEND : SoundEvents.BLOCK_PISTON_CONTRACT,
                            SoundCategory.BLOCKS, 0.7f, next == DOOR_H ? 1.1f : 0.8f);
                }
            }
        }
    }

    private static void beginEnter(MinecraftServer server, ServerWorld world, CarCustomizationStorage.GarageData g,
                                   ServerPlayerEntity player, Entity car) {
        RaceTrackManager.CarConfig saved = CarCustomizationStorage.get(server).getConfig(player.getUuid());
        RaceTrackManager.applyCarConfigSafely(car, saved);

        BlockPos spotBlock = g.insideSpot(SPOT_DEPTH);
        Vec3d spotPos = new Vec3d(spotBlock.getX() + 0.5, g.doorCenter().getY() + 1.05, spotBlock.getZ() + 0.5);
        Vec3d startPos = car.getPos();
        float yaw = g.insideYaw();

        GarageSession session = new GarageSession(player.getUuid(), car.getUuid(), g, world, saved, startPos, spotPos, yaw);
        ACTIVE_SESSIONS.put(player.getUuid(), session);

        // Immediately force door open for entry
        DOOR_OPEN_LEVEL.put(garageKey(g), DOOR_H);
        setDoorBlocks(world, g, DOOR_H);

        world.playSound(null, g.doorCenter(), SoundEvents.BLOCK_IRON_DOOR_OPEN, SoundCategory.BLOCKS, 0.9f, 0.9f);
        sendState(player, 1, session);
    }

    private static void beginExit(GarageSession session, ServerPlayerEntity player) {
        session.phase = SessionPhase.EXITING;
        session.tick = 0;
        session.startPos = session.targetPos;
        BlockPos outBlock = session.garage.outsideSpot(5);
        session.targetPos = new Vec3d(outBlock.getX() + 0.5, session.garage.doorCenter().getY() + 1.05, outBlock.getZ() + 0.5);
        session.carYaw = session.garage.outsideYaw();

        // Open door for exit
        DOOR_OPEN_LEVEL.put(garageKey(session.garage), DOOR_H);
        setDoorBlocks(session.world, session.garage, DOOR_H);

        session.world.playSound(null, session.garage.doorCenter(), SoundEvents.BLOCK_PISTON_EXTEND, SoundCategory.BLOCKS, 0.9f, 1.05f);
        sendState(player, 3, session);
    }

    private static void sendState(ServerPlayerEntity player, int phase, GarageSession s) {
        BlockPos spot = s.garage.insideSpot(SPOT_DEPTH);
        try {
            ServerPlayNetworking.send(player, new GarageNetwork.GarageStatePayload(
                    phase,
                    spot.getX() + 0.5, s.garage.doorCenter().getY() + 1.05, spot.getZ() + 0.5,
                    s.garage.insideYaw(),
                    s.garage.dirX(), s.garage.dirZ(),
                    s.currentConfig.primaryColor(), s.currentConfig.secondaryColor(), s.currentConfig.emblemId()
            ));
        } catch (Throwable ignored) {
        }
    }

    private static ServerWorld findWorld(MinecraftServer server, String dimId) {
        for (ServerWorld sw : server.getWorlds()) {
            if (sw.getRegistryKey().getValue().toString().equals(dimId)) {
                return sw;
            }
        }
        return null;
    }

    private static float easeInOutCubic(float t) {
        return t < 0.5f ? 4.0f * t * t * t : 1.0f - (float) Math.pow(-2.0f * t + 2.0f, 3) / 2.0f;
    }

    private static Vec3d lerpVec(Vec3d a, Vec3d b, float t) {
        return new Vec3d(
                a.x + (b.x - a.x) * t,
                a.y + (b.y - a.y) * t,
                a.z + (b.z - a.z) * t
        );
    }
}
