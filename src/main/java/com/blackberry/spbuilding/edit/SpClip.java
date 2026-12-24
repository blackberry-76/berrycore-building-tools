package com.blackberry.spbuilding.edit;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** 剪貼簿：一個盒子的方塊狀態（只有狀態，箱子內容 / 告示牌文字這一版沒有存）。索引 = (y * sz + z) * sx + x */
public final class SpClip {

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    public final int sx, sy, sz;
    public final BlockState[] cells;
    public int nonAir;

    public SpClip(int sx, int sy, int sz) {
        if (sx < 1 || sy < 1 || sz < 1) throw new IllegalArgumentException("Invalid clip dims: " + sx + "x" + sy + "x" + sz);
        long vol = (long) sx * sy * sz;
        if (vol > Integer.MAX_VALUE) throw new IllegalArgumentException("Clip volume overflow: " + vol);
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        this.cells = new BlockState[(int) vol];
    }

    public BlockState get(int x, int y, int z) { return cells[(y * sz + z) * sx + x]; }

    /** 計算方塊盒體積（防整數與 long 溢位，超過上限時回傳 Long.MAX_VALUE） */
    public static long volume(BlockPos a, BlockPos b) {
        long dx = Math.abs((long) a.getX() - b.getX()) + 1L;
        long dy = Math.abs((long) a.getY() - b.getY()) + 1L;
        long dz = Math.abs((long) a.getZ() - b.getZ()) + 1L;
        if (dx > Long.MAX_VALUE / dy) return Long.MAX_VALUE;
        long xy = dx * dy;
        if (xy > Long.MAX_VALUE / dz) return Long.MAX_VALUE;
        return xy * dz;
    }

    /** 讀一個盒子（呼叫前先檢查大小；跳過未載入或超出建置高度的格子以避免強制載入區塊） */
    public static SpClip read(BlockGetter g, BlockPos a, BlockPos b) {
        int x0 = Math.min(a.getX(), b.getX()), y0 = Math.min(a.getY(), b.getY()), z0 = Math.min(a.getZ(), b.getZ());
        SpClip c = new SpClip(Math.abs(a.getX() - b.getX()) + 1, Math.abs(a.getY() - b.getY()) + 1, Math.abs(a.getZ() - b.getZ()) + 1);
        Level lvl = g instanceof Level l ? l : null;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int i = 0;
        for (int y = 0; y < c.sy; y++) {
            for (int z = 0; z < c.sz; z++) {
                for (int x = 0; x < c.sx; x++) {
                    m.set(x0 + x, y0 + y, z0 + z);
                    BlockState s = (lvl != null && (lvl.isOutsideBuildHeight(m) || !lvl.isLoaded(m))) ? AIR : g.getBlockState(m);
                    c.cells[i++] = s;
                    if (!s.isAir()) c.nonAir++;
                }
            }
        }
        return c;
    }
}
