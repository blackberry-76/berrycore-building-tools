package com.blackberry.spbuilding;

import com.blackberry.spbuilding.edit.SpEditServer;
import com.blackberry.spbuilding.network.SpClipUpload;
import com.blackberry.spbuilding.network.SpEditAction;
import com.blackberry.spbuilding.network.SpStatusPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 建圖工具（自用）：遊戲內的建圖編輯器。按 B 打開。
 * 模組本身不依賴 BerryCore；server 端算要改哪些方塊、分批放（不卡伺服器）、記錄復原 / 重做。
 */
@Mod(SpBuilding.MOD_ID)
public class SpBuilding {
    public static final String MOD_ID = "berry_sp_building";

    public SpBuilding(IEventBus modEventBus) {
        modEventBus.addListener((RegisterPayloadHandlersEvent event) -> {
            var r = event.registrar("1");
            r.playToServer(SpEditAction.TYPE, SpEditAction.STREAM_CODEC, SpEditServer::handleAction);
            r.playToServer(SpClipUpload.TYPE, SpClipUpload.STREAM_CODEC, SpEditServer::handleUpload);
            r.playToClient(SpStatusPayload.TYPE, SpStatusPayload.STREAM_CODEC,
                    (pl, ctx) -> clientCall("SpEditorClient", "handleStatus", SpStatusPayload.class, pl, ctx));
        });
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }

    /** client 的 class 用反射叫（這個 class 兩邊都會載入，不能直接碰 client 的 class） */
    private static void clientCall(String cls, String method, Class<?> type, Object payload, IPayloadContext ctx) {
        try {
            Class.forName("com.blackberry.spbuilding.client." + cls)
                    .getMethod(method, type, IPayloadContext.class)
                    .invoke(null, payload, ctx);
        } catch (Exception e) {
            Throwable cause = e instanceof java.lang.reflect.InvocationTargetException ite && ite.getCause() != null ? ite.getCause() : e;
            com.mojang.logging.LogUtils.getLogger().error("[sp_building payload] {}.{} 執行失敗", cls, method, cause);
        }
    }
}
