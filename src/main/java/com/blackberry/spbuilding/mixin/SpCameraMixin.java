package com.blackberry.spbuilding.mixin;

import com.blackberry.spbuilding.client.SpEditorClient;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 編輯器的俯瞰相機：鏡頭拉到玩家後上方。NeoForge 的 ViewportEvent 只能改角度不能改位置，所以用 mixin（寫法照 core 的 CameraAimMixin）。
 * client-only：必須放在 mixins.json 的 "client" 陣列。
 */
@Mixin(Camera.class)
public abstract class SpCameraMixin {

    @Shadow private boolean detached;

    @Shadow protected abstract void setPosition(Vec3 pos);

    @Shadow protected abstract void setRotation(float yRot, float xRot);

    @Inject(method = "setup", at = @At("TAIL"))
    private void berry_sp_building$overview(BlockGetter level, Entity entity, boolean isDetached, boolean thirdPersonReverse,
                                             float partialTick, CallbackInfo ci) {
        Vec3 pos = SpEditorClient.overviewCamera(level, entity, partialTick);
        if (pos == null) return;
        // F5 正面視角會把角度轉 180 度，這裡一律用玩家的視線方向
        this.setRotation(entity.getViewYRot(partialTick), entity.getViewXRot(partialTick));
        this.setPosition(pos);
        this.detached = true;   // 讓玩家自己的身體畫出來（當作「我在這裡」的記號）
    }
}
