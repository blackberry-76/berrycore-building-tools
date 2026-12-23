package com.blackberry.spbuilding.edit;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/** 剪貼簿：一個盒子的方塊狀態（只有狀態，箱子內容 / 告示牌文字這一版沒有存）。索引 = (y * sz + z) * sx + x */
public final class SpClip {

    public final int sx, sy, sz;
    public final BlockState[] cells;
    public int nonAir;

    public SpClip(int sx, int sy, int sz) {
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        this.cells = new BlockState[sx * sy * sz];
    }

    public BlockState get(int x, int y, int z) { return cells[(y * sz + z) * sx + x]; }

    public static long volume(BlockPos a, BlockPos b) {
        return (long) (Math.abs(a.getX() - b.getX()) + 1) * (Math.abs(a.getY() - b.getY()) + 1) * (Math.abs(a.getZ() - b.getZ()) + 1);
    }

    /** 讀一個盒子（呼叫前先檢查大小） */
    public static SpClip read(BlockGetter g, BlockPos a, BlockPos b) {
        int x0 = Math.min(a.getX(), b.getX()), y0 = Math.min(a.getY(), b.getY()), z0 = Math.min(a.getZ(), b.getZ());
        SpClip c = new SpClip(Math.abs(a.getX() - b.getX()) + 1, Math.abs(a.getY() - b.getY()) + 1, Math.abs(a.getZ() - b.getZ()) + 1);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int i = 0;
        for (int y = 0; y < c.sy; y++) {
            for (int z = 0; z < c.sz; z++) {
                for (int x = 0; x < c.sx; x++) {
                    BlockState s = g.getBlockState(m.set(x0 + x, y0 + y, z0 + z));
                    c.cells[i++] = s;
                    if (!s.isAir()) c.nonAir++;
                }
            }
        }
        return c;
    }
}
