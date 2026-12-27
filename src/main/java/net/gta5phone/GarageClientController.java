package net.gta5phone;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Vec3d;

/**
 * Client-side controller for Los Santos Customs:
 * - Tracks current animation phase (0 = inactive, 1 = entering, 2 = tuning UI open, 3 = exiting)
 * - Hides HUD / hotbar and hand during the garage sequence
 * - Computes smooth cinematic 3/4 side-above camera angle inspecting the car inside the box
 */
public final class GarageClientController {
    private static int phase = 0; // 0=inactive, 1=entering, 2=tuning, 3=exiting
    private static double spotX, spotY, spotZ;
    private static float carYaw;
    private static int dirX = 0, dirZ = 1;
    private static int initialPrimary = 10, initialSecondary = 7, initialEmblem = 0;

    private static boolean prevHudHidden = false;
    private static boolean hudOverridden = false;

    private GarageClientController() {
    }

    public static void registerClientReceivers() {
        ClientPlayNetworking.registerGlobalReceiver(GarageNetwork.SyncSavedCarConfigPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> {
                    int p = payload.primaryColor();
                    int s = payload.secondaryColor();
                    int e = payload.emblemId();
                    RaceLobbyData.setLocalCarConfig(p, s, e);
                    if (ctx.client().player != null) {
                        RaceTrackManager.setPlayerCarConfig(ctx.client().player.getUuid(), p, s, e);
                    }
                }));

        ClientPlayNetworking.registerGlobalReceiver(GarageNetwork.GarageStatePayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> handleStateUpdate(ctx.client(), payload)));
    }

    private static void handleStateUpdate(MinecraftClient client, GarageNetwork.GarageStatePayload p) {
        phase = p.phase();
        spotX = p.spotX();
        spotY = p.spotY();
        spotZ = p.spotZ();
        carYaw = p.carYaw();
        dirX = p.dirX();
        dirZ = p.dirZ();
        initialPrimary = p.primaryColor();
        initialSecondary = p.secondaryColor();
        initialEmblem = p.emblemId();

        if (client == null) {
            return;
        }

        if (phase == 1) {
            // Entering animation: close phone, hide HUD, lock controls
            PhoneState.forceClose();
            if (!hudOverridden) {
                prevHudHidden = client.options.hudHidden;
                hudOverridden = true;
            }
            client.options.hudHidden = true;
            if (client.currentScreen != null) {
                client.setScreen(null);
            }
        } else if (phase == 2) {
            // Drive-in complete -> open tuning buttons screen!
            if (!hudOverridden) {
                prevHudHidden = client.options.hudHidden;
                hudOverridden = true;
            }
            client.options.hudHidden = true;
            client.setScreen(new GarageTuningScreen(initialPrimary, initialSecondary, initialEmblem));
        } else if (phase == 3) {
            // Drive-out animation: close tuning UI, keep HUD hidden until car exits
            if (client.currentScreen instanceof GarageTuningScreen) {
                client.setScreen(null);
            }
            if (hudOverridden) {
                client.options.hudHidden = true;
            }
        } else {
            // Inactive / done: restore HUD and player control
            if (client.currentScreen instanceof GarageTuningScreen) {
                client.setScreen(null);
            }
            if (hudOverridden) {
                client.options.hudHidden = prevHudHidden;
                hudOverridden = false;
            }
        }
    }

    public static boolean isActive() {
        return phase != 0;
    }

    public static int getPhase() {
        return phase;
    }

    public static boolean shouldOverrideCamera() {
        return phase == 1 || phase == 2 || phase == 3;
    }

    public static Vec3d getCameraPos() {
        // Right vector relative to garage forward (dirX, dirZ)
        double rx = -dirZ;
        double rz = dirX;
        if (phase == 3) {
            // Exiting shot: slightly outside and to the side watching the car roll out
            double cx = spotX - dirX * 5.2 + rx * 3.4;
            double cy = spotY + 2.25;
            double cz = spotZ - dirZ * 5.2 + rz * 3.4;
            return new Vec3d(cx, cy, cz);
        }
        // Classic GTA 5 Los Santos Customs 3/4 front-right elevated inspection shot
        // Shifted slightly right so the car stays framed in the center-right next to the left tuning panel
        double cx = spotX + dirX * 3.4 + rx * 3.2;
        double cy = spotY + 1.95;
        double cz = spotZ + dirZ * 3.4 + rz * 3.2;
        return new Vec3d(cx, cy, cz);
    }

    public static Vec3d getCameraLookAt() {
        // Look slightly to the left of the car so the car sits right of center, clear of the left UI panel
        double rx = -dirZ;
        double rz = dirX;
        return new Vec3d(spotX - rx * 0.45, spotY + 0.72, spotZ - rz * 0.45);
    }

    public static float getCameraYaw(Vec3d camPos, Vec3d target) {
        double dx = target.x - camPos.x;
        double dz = target.z - camPos.z;
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    public static float getCameraPitch(Vec3d camPos, Vec3d target) {
        double dx = target.x - camPos.x;
        double dy = target.y - camPos.y;
        double dz = target.z - camPos.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        return (float) -Math.toDegrees(Math.atan2(dy, Math.max(0.0001, horiz)));
    }

    public static void sendPreview(int primary, int secondary, int emblem) {
        try {
            ClientPlayNetworking.send(new GarageNetwork.GaragePreviewConfigPayload(primary, secondary, emblem));
        } catch (Throwable ignored) {
        }
    }

    public static void sendSaveAndExit(int primary, int secondary, int emblem) {
        RaceLobbyData.setLocalCarConfig(primary, secondary, emblem);
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null && client.player != null) {
            RaceTrackManager.setPlayerCarConfig(client.player.getUuid(), primary, secondary, emblem);
        }
        try {
            ClientPlayNetworking.send(new GarageNetwork.GarageSaveAndExitPayload(primary, secondary, emblem));
        } catch (Throwable ignored) {
        }
    }

    public static void sendCancelExit() {
        try {
            ClientPlayNetworking.send(GarageNetwork.GarageCancelExitPayload.INSTANCE);
        } catch (Throwable ignored) {
        }
    }
}
