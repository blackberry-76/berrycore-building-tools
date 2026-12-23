package com.blackberry.spbuilding.edit;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 筆刷形狀 + 特殊筆刷的規則（client 畫預覽、server 真的改，兩邊用同一份）。
 * 寬 w（X、Z）× 高 h（Y）：每一軸的範圍 lo(n) .. lo(n)+n-1，以點到的那一格為中心。球形 = 橢球。
 */
public final class SpShape {

    public static final int CUBE = 0, SPHERE = 1, CYLINDER = 2;
    /** 特殊筆刷：實心 / 塗色 / 表面 / 覆蓋 */
    public static final int SOLID = 0, PAINT = 1, SURFACE = 2, COVER = 3;

    /** 形狀放置：外框裡的方塊 / 圓柱（照 axis）/ 橢球 */
    public static final int F_BOX = 0, F_CYL = 1, F_BALL = 2;

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private SpShape() {}

    public static int lo(int w) { return -((w - 1) / 2); }

    public static int hi(int w) { return lo(w) + w - 1; }

    /** (dx, dy, dz) = 相對中心的格子，有沒有在形狀裡（寬 w、高 h） */
    public static boolean inside(int shape, int w, int h, int dx, int dy, int dz) {
        if (shape == CUBE) return true;
        double c = lo(w) + (w - 1) / 2.0, cy = lo(h) + (h - 1) / 2.0;
        double rx = w / 2.0, ry = h / 2.0;
        double x = dx - c, y = dy - cy, z = dz - c;
        boolean round = w > 2 && x * x + z * z > rx * rx + 0.01;
        if (shape == CYLINDER || h <= 2) return !round;
        if (w <= 2) return true;
        double e = x * x / (rx * rx) + y * y / (ry * ry) + z * z / (rx * rx);
        return e <= 1.0 + 0.01 / Math.min(rx * rx, ry * ry);
    }

    /**
     * 形狀放置：外框大小 sx × sy × sz，(x, y, z) = 外框裡的格子（0 起算）有沒有在形狀裡。
     * 圓柱：axis 那一軸是長度，另外兩軸畫橢圓。空心：形狀裡、但旁邊有一格在形狀外（圓柱不算兩頭 = 管子）。
     */
    public static boolean form(int form, int axis, boolean hollow, int sx, int sy, int sz, int x, int y, int z) {
        if (!formSolid(form, axis, sx, sy, sz, x, y, z)) return false;
        if (!hollow) return true;
        for (Direction d : Direction.values()) {
            if (form == F_CYL && d.getAxis().ordinal() == axis) continue;
            int nx = x + d.getStepX(), ny = y + d.getStepY(), nz = z + d.getStepZ();
            if (nx < 0 || ny < 0 || nz < 0 || nx >= sx || ny >= sy || nz >= sz) return true;
            if (!formSolid(form, axis, sx, sy, sz, nx, ny, nz)) return true;
        }
        return false;
    }

    private static boolean formSolid(int form, int axis, int sx, int sy, int sz, int x, int y, int z) {
        if (form == F_BOX) return true;
        double ex = axisPart(sx, x), ey = axisPart(sy, y), ez = axisPart(sz, z);
        double e = form == F_CYL ? (axis == 0 ? ey + ez : axis == 1 ? ex + ez : ex + ey) : ex + ey + ez;
        return e <= 1.0001;
    }

    /** 這一軸的 ((i - 中心) / 半徑)²，半徑 = n / 2 */
    private static double axisPart(int n, int i) {
        if (n <= 1) return 0;
        double c = (n - 1) / 2.0, r = n / 2.0, d = (i - c) / r;
        return d * d;
    }

    /** 密度（1 ~ 100）：同一筆、同一格每次結果一樣 */
    public static boolean keep(long seed, int x, int y, int z, int density) {
        if (density >= 100) return true;
        if (density <= 0) return false;
        long h = seed ^ (BlockPos.asLong(x, y, z) * 0x9E3779B97F4A7C15L);
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        h *= 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        return Long.remainderUnsigned(h, 100) < density;
    }

    /** 空的（空氣、草、水這種可以直接蓋掉的） */
    public static boolean open(BlockState s) {
        return s.isAir() || s.canBeReplaced();
    }

    /** 有一面露在外面 */
    public static boolean exposed(BlockGetter g, BlockPos p) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (Direction d : Direction.values()) {
            if (open(g.getBlockState(m.setWithOffset(p, d)))) return true;
        }
        return false;
    }

    /**
     * 這一格要變成什麼（null = 不動）。
     * 畫：實心 = 全部換；塗色 = 只換本來就有的方塊；表面 = 只換露在外面的；覆蓋 = 只放在「下面有方塊的空格」（鋪一層在上面）。
     * 擦：實心 = 全部擦；塗色 = 只擦和選的方塊同一種的；表面 = 剝掉露在外面的一層；覆蓋 = 只擦上面是空的（刮掉最上面一層）。
     */
    public static BlockState target(BlockGetter g, BlockPos pos, BlockState s, int special, boolean erase, BlockState sel) {
        if (erase) {
            if (s.isAir()) return null;
            return switch (special) {
                case PAINT -> s.getBlock() == sel.getBlock() ? AIR : null;
                case SURFACE -> exposed(g, pos) ? AIR : null;
                case COVER -> open(g.getBlockState(pos.above())) ? AIR : null;
                default -> AIR;
            };
        }
        BlockState out = switch (special) {
            case PAINT -> s.isAir() ? null : sel;
            case SURFACE -> !open(s) && exposed(g, pos) ? sel : null;
            case COVER -> open(s) && !open(g.getBlockState(pos.below())) ? sel : null;
            default -> sel;
        };
        return out == s ? null : out;
    }
}
