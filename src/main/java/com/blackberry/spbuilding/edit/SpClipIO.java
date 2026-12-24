package com.blackberry.spbuilding.edit;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 剪貼簿 ↔ 位元組（存檔 .spb 和上傳給 server 用同一種格式，gzip 壓過）。
 * 格式：MAGIC、sx、sy、sz、調色盤（每個方塊狀態一行字「id[屬性=值,…]」）、每格一個 short（調色盤的第幾個）。
 * 方塊狀態用字串存：換了模組版本也讀得回來；不認得的方塊 / 屬性 → 空氣 / 預設值。
 */
public final class SpClipIO {

    private static final int MAGIC = 0x53504231; // "SPB1"
    private static final int MAX_PALETTE_STR = 512;
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    /** 防止惡意 gzip 解壓縮炸彈 (Zip Bomb) 撐爆記憶體 */
    private static final class LimitedInputStream extends InputStream {
        private final InputStream in;
        private long left;
        LimitedInputStream(InputStream in, long limit) { this.in = in; this.left = limit; }
        @Override
        public int read() throws IOException {
            if (left <= 0) throw new ClipException("berry_sp_building.msg.upload_too_large");
            int r = in.read();
            if (r >= 0) left--;
            return r;
        }
        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len <= 0) return 0;
            if (left <= 0) throw new ClipException("berry_sp_building.msg.upload_too_large");
            int n = in.read(b, off, (int) Math.min(len, left));
            if (n > 0) left -= n;
            return n;
        }
        @Override
        public void close() throws IOException { in.close(); }
    }

    public static final class ClipException extends IOException {
        public final String key;
        public final String[] args;
        public ClipException(String key, Object... args) {
            super(key);
            this.key = key;
            this.args = new String[args.length];
            for (int i = 0; i < args.length; i++) this.args[i] = String.valueOf(args[i]);
        }
    }

    private SpClipIO() {}

    public static byte[] encode(SpClip c) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        Map<BlockState, Integer> index = new HashMap<>();
        List<BlockState> palette = new ArrayList<>();
        index.put(AIR, 0);
        palette.add(AIR);
        int[] ids = new int[c.cells.length];
        for (int i = 0; i < ids.length; i++) {
            BlockState s = c.cells[i] == null ? AIR : c.cells[i];
            Integer id = index.get(s);
            if (id == null) {
                if (palette.size() >= 65535) id = 0;
                else {
                    id = palette.size();
                    palette.add(s);
                    index.put(s, id);
                }
            }
            ids[i] = id;
        }
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bos))) {
            out.writeInt(MAGIC);
            out.writeInt(c.sx);
            out.writeInt(c.sy);
            out.writeInt(c.sz);
            out.writeInt(palette.size());
            for (BlockState s : palette) out.writeUTF(stateString(s));
            for (int id : ids) out.writeShort(id);
        }
        return bos.toByteArray();
    }

    /** maxVolume：超過就丟錯（避免讀到壞檔或太大的東西，並限制解壓後位元組防 Zip Bomb） */
    public static SpClip decode(byte[] data, long maxVolume) throws IOException {
        long maxRawBytes = Math.max(4L * 1024 * 1024, maxVolume * 2L + 4L * 1024 * 1024);
        try (DataInputStream in = new DataInputStream(new LimitedInputStream(new GZIPInputStream(new ByteArrayInputStream(data)), maxRawBytes))) {
            int[] d = header(in);
            long vol = (long) d[0] * d[1] * d[2];
            if (vol > maxVolume) throw new ClipException("berry_sp_building.msg.clip_too_large", vol, maxVolume);
            int n = in.readInt();
            if (n < 1 || n > 65535) throw new ClipException("berry_sp_building.msg.clip_bad_palette");
            BlockState[] palette = new BlockState[n];
            for (int i = 0; i < n; i++) {
                String str = in.readUTF();
                if (str.length() > MAX_PALETTE_STR) throw new ClipException("berry_sp_building.msg.clip_bad_palette");
                palette[i] = parse(str);
            }
            SpClip c = new SpClip(d[0], d[1], d[2]);
            for (int i = 0; i < c.cells.length; i++) {
                int id = in.readUnsignedShort();
                BlockState s = id < n ? palette[id] : AIR;
                c.cells[i] = s;
                if (!s.isAir()) c.nonAir++;
            }
            return c;
        }
    }

    /** 只讀大小（列檔案用）：{sx, sy, sz}；讀不到 = null */
    public static int[] dims(InputStream raw) {
        try (DataInputStream in = new DataInputStream(new LimitedInputStream(new GZIPInputStream(raw), 64))) {
            return header(in);
        } catch (IOException e) {
            return null;
        }
    }

    private static int[] header(DataInputStream in) throws IOException {
        if (in.readInt() != MAGIC) throw new ClipException("berry_sp_building.msg.clip_bad_magic");
        int sx = in.readInt(), sy = in.readInt(), sz = in.readInt();
        if (sx < 1 || sy < 1 || sz < 1 || sx > 4096 || sy > 4096 || sz > 4096) throw new ClipException("berry_sp_building.msg.clip_bad_size");
        return new int[]{sx, sy, sz};
    }

    public static String stateString(BlockState s) {
        StringBuilder b = new StringBuilder(BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString());
        if (!s.getValues().isEmpty()) {
            b.append('[');
            boolean first = true;
            for (Map.Entry<Property<?>, Comparable<?>> e : s.getValues().entrySet()) {
                if (!first) b.append(',');
                first = false;
                b.append(e.getKey().getName()).append('=').append(valueName(e.getKey(), e.getValue()));
            }
            b.append(']');
        }
        return b.toString();
    }

    public static BlockState parse(String str) {
        int br = str.indexOf('[');
        ResourceLocation rl = ResourceLocation.tryParse(br < 0 ? str : str.substring(0, br));
        if (rl == null || !BuiltInRegistries.BLOCK.containsKey(rl)) return AIR;
        BlockState s = BuiltInRegistries.BLOCK.get(rl).defaultBlockState();
        if (br >= 0 && str.endsWith("]")) {
            for (String kv : str.substring(br + 1, str.length() - 1).split(",")) {
                int eq = kv.indexOf('=');
                if (eq < 0) continue;
                Property<?> p = s.getBlock().getStateDefinition().getProperty(kv.substring(0, eq));
                if (p != null) s = withValue(s, p, kv.substring(eq + 1));
            }
        }
        return s;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String valueName(Property<T> p, Comparable<?> v) {
        return p.getName((T) v);
    }

    private static <T extends Comparable<T>> BlockState withValue(BlockState s, Property<T> p, String v) {
        return p.getValue(v).map(val -> s.setValue(p, val)).orElse(s);
    }
}
