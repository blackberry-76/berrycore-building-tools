package com.blackberry.spbuilding.network;

import com.blackberry.spbuilding.SpBuilding;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * 編輯器的一個動作 — Client → Server。位置用 BlockPos.asLong。
 * BRUSH：a = 筆刷中心；BOX：a、b = 兩個角；FLOOD：a = 點的方塊；COPY：a、b = 兩個角；PASTE：a = 放的位置。
 * state = Block.getId(方塊狀態)；shape / special / size（寬）/ height（高）/ density / erase 照編輯器左邊的設定。
 * SHAPE：a、b = 形狀的外框（兩個角）；shape = 形狀（SpShape.F_*）、rot = 1 空心、mirror = 圓柱的軸（0 X、1 Y、2 Z）。
 * MODE：special = 1 進編輯器（切觀察者）、0 離開（切回原本的模式）。
 * stroke：同一筆（按住拖）用同一個號碼，server 把它併成一步復原。PASTE 的 special = 1 → 連空氣一起貼。
 */
public record SpEditAction(int op, int stroke, long a, long b, int state, int shape, int special, int size,
                           int height, int density, boolean erase, long seed, int rot, int mirror) implements CustomPacketPayload {

    public static final int BRUSH = 0, BOX = 1, FLOOD = 2, COPY = 3, PASTE = 4, UNDO = 5, REDO = 6, CANCEL = 7, HELLO = 8, SHAPE = 9, MODE = 10;

    public static final Type<SpEditAction> TYPE = new Type<>(SpBuilding.id("edit"));

    public static final StreamCodec<ByteBuf, SpEditAction> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public SpEditAction decode(ByteBuf b) {
            int op = b.readByte();
            int stroke = ByteBufCodecs.VAR_INT.decode(b);
            long a = b.readLong(), bb = b.readLong();
            int state = ByteBufCodecs.VAR_INT.decode(b);
            int shape = b.readByte(), special = b.readByte();
            int size = Math.max(1, Math.min(64, ByteBufCodecs.VAR_INT.decode(b)));
            int height = Math.max(1, Math.min(64, ByteBufCodecs.VAR_INT.decode(b)));
            int density = Math.max(0, Math.min(100, (int) b.readByte()));
            boolean erase = b.readBoolean();
            long seed = b.readLong();
            int rot = b.readByte() & 3, mirror = b.readByte() & 3;
            return new SpEditAction(op, stroke, a, bb, state, shape, special, size, height, density, erase, seed, rot, mirror);
        }

        @Override
        public void encode(ByteBuf b, SpEditAction p) {
            b.writeByte(p.op());
            ByteBufCodecs.VAR_INT.encode(b, p.stroke());
            b.writeLong(p.a());
            b.writeLong(p.b());
            ByteBufCodecs.VAR_INT.encode(b, p.state());
            b.writeByte(p.shape());
            b.writeByte(p.special());
            ByteBufCodecs.VAR_INT.encode(b, p.size());
            ByteBufCodecs.VAR_INT.encode(b, p.height());
            b.writeByte(p.density());
            b.writeBoolean(p.erase());
            b.writeLong(p.seed());
            b.writeByte(p.rot());
            b.writeByte(p.mirror());
        }
    };

    /** 只要 op 的動作（復原、重做、停止、問狀態） */
    public static SpEditAction simple(int op) {
        return new SpEditAction(op, 0, 0L, 0L, 0, 0, 0, 1, 1, 100, false, 0L, 0, 0);
    }

    /** 進 / 出編輯器：切觀察者 / 切回原本的模式 */
    public static SpEditAction mode(boolean enter) {
        return new SpEditAction(MODE, 0, 0L, 0L, 0, 0, enter ? 1 : 0, 1, 1, 100, false, 0L, 0, 0);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
