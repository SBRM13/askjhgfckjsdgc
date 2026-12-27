package net.gta5phone.mixin;

import net.gta5phone.GarageClientController;
import net.gta5phone.RaceSessionClient;
import net.minecraft.client.Keyboard;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.registry.Registries;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * - Completely blocks F during an active race so Panto/vanilla never dismounts the player.
 * - Completely blocks Q (old Panto tuning screen) when riding a benefactor:panto / pico:duo
 *   or during a Los Santos Customs garage sequence.
 */
@Mixin(Keyboard.class)
public class KeyboardMixin {
    @Inject(method = "onKey", at = @At("HEAD"), cancellable = true)
    private void gta5phone$blockRaceAndOldTuningKeys(long window, int key, int scancode, int action, int modifiers, CallbackInfo ci) {
        if (key == GLFW.GLFW_KEY_F && RaceSessionClient.isRaceActive()) {
            ci.cancel();
            return;
        }
        if (key == GLFW.GLFW_KEY_Q) {
            if (GarageClientController.isActive()) {
                ci.cancel();
                return;
            }
            MinecraftClient client = MinecraftClient.getInstance();
            if (client != null && client.player != null && client.player.hasVehicle() && client.currentScreen == null) {
                Entity vehicle = client.player.getVehicle();
                if (vehicle != null) {
                    String id = Registries.ENTITY_TYPE.getId(vehicle.getType()).toString();
                    if (id.equals("benefactor:panto") || id.equals("pico:duo")) {
                        ci.cancel();
                    }
                }
            }
        }
    }
}
