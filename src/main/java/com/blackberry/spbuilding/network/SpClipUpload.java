package com.blackberry.spbuilding.network;

import com.blackberry.spbuilding.SpBuilding;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * 把存檔（SpClipIO 的格式）上傳成 server 的剪貼簿 — Client → Server。
 * 一個封包最多 PART 位元組（client → server 的自訂封包有 32767 的上限），大的檔案切成好幾份，id 一樣、part 從 0 開始。
 */
public record SpClipUpload(int id, int part, int parts, byte[] data) implements CustomPacketPayload {

    public static final int PART = 30_000;
    public static final int MAX_PARTS = 1200;

    public static final Type<SpClipUpload> TYPE = new Type<>(SpBuilding.id("clip_upload"));

    public static final StreamCodec<ByteBuf, SpClipUpload> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public SpClipUpload decode(ByteBuf b) {
            int id = ByteBufCodecs.VAR_INT.decode(b);
            int part = ByteBufCodecs.VAR_INT.decode(b);
            int parts = ByteBufCodecs.VAR_INT.decode(b);
            if (parts < 1 || parts > MAX_PARTS || part < 0 || part >= parts) {
                throw new IllegalArgumentException("clip_upload invalid part " + part + "/" + parts);
            }
            int len = ByteBufCodecs.VAR_INT.decode(b);
            if (len < 0 || len > PART) throw new IllegalArgumentException("clip_upload too big: " + len);
            byte[] data = new byte[len];
            b.readBytes(data);
            return new SpClipUpload(id, part, parts, data);
        }

        @Override
        public void encode(ByteBuf b, SpClipUpload p) {
            if (p.data() == null || p.data().length > PART) {
                throw new IllegalArgumentException("clip_upload encode overflow");
            }
            ByteBufCodecs.VAR_INT.encode(b, p.id());
            ByteBufCodecs.VAR_INT.encode(b, p.part());
            ByteBufCodecs.VAR_INT.encode(b, p.parts());
            ByteBufCodecs.VAR_INT.encode(b, p.data().length);
            b.writeBytes(p.data());
        }
    };

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
