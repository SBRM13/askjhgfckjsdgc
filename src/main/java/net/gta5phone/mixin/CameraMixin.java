package net.gta5phone.mixin;

import net.gta5phone.GarageClientController;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Overrides camera position and angle during the Los Santos Customs drive-in,
 * tuning, and drive-out cinematic sequence.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow
    protected abstract void setPos(double x, double y, double z);

    @Shadow
    protected abstract void setRotation(float yaw, float pitch);

    @Inject(method = "update", at = @At("TAIL"))
    private void gta5phone$lscCinematicCamera(BlockView area, Entity focusedEntity, boolean thirdPerson,
                                              boolean inverseView, float tickDelta, CallbackInfo ci) {
        if (!GarageClientController.shouldOverrideCamera()) {
            return;
        }
        Vec3d camPos = GarageClientController.getCameraPos();
        Vec3d lookAt = GarageClientController.getCameraLookAt();
        this.setPos(camPos.x, camPos.y, camPos.z);
        this.setRotation(
                GarageClientController.getCameraYaw(camPos, lookAt),
                GarageClientController.getCameraPitch(camPos, lookAt)
        );
    }
}
