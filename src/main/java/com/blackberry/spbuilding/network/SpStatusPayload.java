package com.blackberry.spbuilding.network;

import com.blackberry.spbuilding.SpBuilding;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.ArrayList;
import java.util.List;

/**
 * 編輯器狀態 — Server → Client：可以復原 / 重做幾步、還有幾格在排隊、剪貼簿大小（沒有 = 0）、一句提示翻譯鍵與參數（空 = 沒有）。
 */
public record SpStatusPayload(int undo, int redo, int pending, int clipX, int clipY, int clipZ, String msgKey, List<String> msgArgs)
        implements CustomPacketPayload {

    public static final Type<SpStatusPayload> TYPE = new Type<>(SpBuilding.id("status"));

    public static final StreamCodec<ByteBuf, SpStatusPayload> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public SpStatusPayload decode(ByteBuf b) {
            int undo = ByteBufCodecs.VAR_INT.decode(b);
            int redo = ByteBufCodecs.VAR_INT.decode(b);
            int pending = ByteBufCodecs.VAR_INT.decode(b);
            int clipX = ByteBufCodecs.VAR_INT.decode(b);
            int clipY = ByteBufCodecs.VAR_INT.decode(b);
            int clipZ = ByteBufCodecs.VAR_INT.decode(b);
            String key = ByteBufCodecs.stringUtf8(128).decode(b);
            int n = Math.max(0, Math.min(8, ByteBufCodecs.VAR_INT.decode(b)));
            List<String> args = n == 0 ? List.of() : new ArrayList<>(n);
            for (int i = 0; i < n; i++) args.add(ByteBufCodecs.stringUtf8(128).decode(b));
            return new SpStatusPayload(undo, redo, pending, clipX, clipY, clipZ, key, args);
        }

        @Override
        public void encode(ByteBuf b, SpStatusPayload p) {
            ByteBufCodecs.VAR_INT.encode(b, p.undo());
            ByteBufCodecs.VAR_INT.encode(b, p.redo());
            ByteBufCodecs.VAR_INT.encode(b, p.pending());
            ByteBufCodecs.VAR_INT.encode(b, p.clipX());
            ByteBufCodecs.VAR_INT.encode(b, p.clipY());
            ByteBufCodecs.VAR_INT.encode(b, p.clipZ());
            String k = p.msgKey() == null ? "" : p.msgKey();
            ByteBufCodecs.stringUtf8(128).encode(b, k.length() > 128 ? k.substring(0, 128) : k);
            List<String> args = p.msgArgs() == null ? List.of() : p.msgArgs();
            int n = Math.min(8, args.size());
            ByteBufCodecs.VAR_INT.encode(b, n);
            for (int i = 0; i < n; i++) {
                String s = args.get(i) == null ? "" : args.get(i);
                ByteBufCodecs.stringUtf8(128).encode(b, s.length() > 120 ? s.substring(0, 120) : s);
            }
        }
    };

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
