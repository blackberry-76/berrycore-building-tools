package com.blackberry.spbuilding.client;

import com.blackberry.spbuilding.SpBuilding;
import com.blackberry.spbuilding.network.SpStatusPayload;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * 編輯器的 client 端：開編輯器的按鍵（預設 B）、server 送來的狀態、每一幀的鏡頭矩陣（滑鼠 → 世界的射線）、世界裡的預覽。
 */
@EventBusSubscriber(modid = SpBuilding.MOD_ID, value = Dist.CLIENT)
public final class SpEditorClient {

    public static final KeyMapping.Category KEY_CATEGORY = new KeyMapping.Category(SpBuilding.id("main"));
    public static KeyMapping openKey;

    /** server 送來的狀態 */
    static int undo, redo, pending, clipX, clipY, clipZ;
    static String msg = "";
    static long msgAt;

    /** 這一幀的鏡頭 */
    static Vec3 cam = Vec3.ZERO;
    static Matrix4f invVp;

    private SpEditorClient() {}

    static void register(RegisterKeyMappingsEvent event) {
        event.registerCategory(KEY_CATEGORY);
        openKey = new KeyMapping("key.berry_sp_building.open", InputConstants.Type.KEYBOARD, InputConstants.KEY_B, KEY_CATEGORY);
        event.register(openKey);
    }

    public static void handleStatus(SpStatusPayload p, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            undo = p.undo();
            redo = p.redo();
            pending = p.pending();
            clipX = p.clipX();
            clipY = p.clipY();
            clipZ = p.clipZ();
            if (!p.msgKey().isEmpty()) toast(I18n.get(p.msgKey(), p.msgArgs().toArray()));
        });
    }

    static void toast(String s) {
        msg = s;
        msgAt = System.currentTimeMillis();
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (openKey == null) return;
        while (openKey.consumeClick()) {
            if (mc.player != null && mc.gui.screen() == null) mc.gui.setScreen(new SpEditorScreen());
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        undo = redo = pending = clipX = clipY = clipZ = 0;
        msg = "";
        msgAt = 0L;
        cam = Vec3.ZERO;
        invVp = null;
        SpEditorScreen.resetWorldState();
    }

    @SubscribeEvent
    public static void onSubmitGeometry(SubmitCustomGeometryEvent e) {
        if (!(Minecraft.getInstance().gui.screen() instanceof SpEditorScreen screen)) return;
        CameraRenderState cs = e.getLevelRenderState().cameraRenderState;
        cam = cs.pos;
        Matrix4f vp = new Matrix4f(cs.projectionMatrix).mul(cs.viewRotationMatrix);
        invVp = Math.abs(vp.determinant()) > 1e-12f ? vp.invert() : null;
        screen.renderWorld(e);
    }

    /**
     * 俯瞰相機的位置（SpCameraMixin 每一幀叫）：編輯器開著、選了俯瞰時，鏡頭在玩家眼睛沿著視線往後退 camDistNow 格；
     * 觀察者模式下直接穿過後方方塊不反彈，避免模型背後靠近牆壁時視角突然跳動。null = 不改（一般的第一人稱）。
     */
    public static Vec3 overviewCamera(BlockGetter level, Entity entity, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof SpEditorScreen) || entity != mc.player) return null;
        double d = SpEditorScreen.camDistNow;
        if (d < 0.5) return null;
        Vec3 eye = entity.getEyePosition(partialTick);
        Vec3 look = Vec3.directionFromRotation(entity.getViewXRot(partialTick), entity.getViewYRot(partialTick));
        Vec3 want = eye.subtract(look.scale(d));
        if (!entity.isSpectator()) {
            BlockHitResult h = level.clip(new ClipContext(eye, want, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, CollisionContext.empty()));
            if (h.getType() != HitResult.Type.MISS) want = h.getLocation().add(look.scale(0.3));
        }
        return want;
    }

    /** GUI 座標 → 從鏡頭出發的方向（單位向量）；26.4.1 使用 Reversed-Z（z=1 近平面、z=0.5 較遠），OpenGL/Vulkan 皆適用 */
    static Vec3 ray(double gx, double gy) {
        Matrix4f inv = invVp;
        if (inv == null) return null;
        Minecraft mc = Minecraft.getInstance();
        int sw = mc.getWindow().getGuiScaledWidth(), sh = mc.getWindow().getGuiScaledHeight();
        if (sw <= 0 || sh <= 0) return null;
        float nx = (float) (gx / sw * 2.0 - 1.0);
        float ny = (float) (1.0 - gy / sh * 2.0);
        Vector3f near = inv.transformProject(nx, ny, 1.0f, new Vector3f());
        Vector3f far = inv.transformProject(nx, ny, 0.5f, new Vector3f());
        Vec3 d = new Vec3(far.x - near.x, far.y - near.y, far.z - near.z);
        return d.lengthSqr() < 1e-12 ? null : d.normalize();
    }
}
