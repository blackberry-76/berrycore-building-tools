package com.blackberry.spbuilding.edit;

import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 貼上的旋轉 / 翻轉（client 預覽、server 真的貼用同一份）。
 * 先翻：mirror bit0 = 左右翻（X），bit1 = 前後翻（Z）；再轉：rot = 往右轉幾個 90 度（從上面看順時針）。
 * 放的位置：旋轉後的盒子底面中心對準目標格。
 */
public final class SpTransform {

    public final int sx, sy, sz, rot, mirror;
    /** 轉完的盒子大小（X、Z；Y 不變） */
    public final int nx, nz;
    private final Rotation rotation;

    public SpTransform(int sx, int sy, int sz, int rot, int mirror) {
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        this.rot = rot & 3;
        this.mirror = mirror & 3;
        this.nx = (this.rot & 1) == 1 ? sz : sx;
        this.nz = (this.rot & 1) == 1 ? sx : sz;
        this.rotation = Rotation.values()[this.rot];
    }

    /** 原本的 (x, z) → 轉完盒子裡的 x */
    public int rx(int x, int z) {
        int mx = (mirror & 1) != 0 ? sx - 1 - x : x, mz = (mirror & 2) != 0 ? sz - 1 - z : z;
        return switch (rot) {
            case 1 -> sz - 1 - mz;
            case 2 -> sx - 1 - mx;
            case 3 -> mz;
            default -> mx;
        };
    }

    /** 原本的 (x, z) → 轉完盒子裡的 z */
    public int rz(int x, int z) {
        int mx = (mirror & 1) != 0 ? sx - 1 - x : x, mz = (mirror & 2) != 0 ? sz - 1 - z : z;
        return switch (rot) {
            case 1 -> mx;
            case 2 -> sz - 1 - mz;
            case 3 -> sx - 1 - mx;
            default -> mz;
        };
    }

    /** 盒子裡的 x → 世界座標要加多少（盒子底面中心對準目標） */
    public int offX(int boxX) { return boxX - nx / 2; }

    public int offZ(int boxZ) { return boxZ - nz / 2; }

    public BlockState state(BlockState s) {
        if ((mirror & 1) != 0) s = s.mirror(Mirror.FRONT_BACK);
        if ((mirror & 2) != 0) s = s.mirror(Mirror.LEFT_RIGHT);
        return rot == 0 ? s : s.rotate(rotation);
    }
}
