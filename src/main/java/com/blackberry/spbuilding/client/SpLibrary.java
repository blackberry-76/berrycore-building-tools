package com.blackberry.spbuilding.client;

import com.blackberry.spbuilding.edit.SpClip;
import com.blackberry.spbuilding.edit.SpClipIO;
import net.minecraft.client.resources.language.I18n;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 右邊「存檔」欄的檔案：遊戲根目錄的 berry_sp_building/（跟 mods、config、saves 同一層，打包模組包不會帶到）。
 * 存檔 = .spb（SpClipIO 的格式），資料夾 = 一般資料夾。全部在 client 這邊，server 不碰檔案。
 */
final class SpLibrary {

    static final String EXT = ".spb";
    /** 讀檔上限（壓縮後的位元組，與 server MAX_UPLOAD 對齊） */
    static final int MAX_FILE = 16 * 1024 * 1024;

    record Entry(String name, Path path, boolean dir, int sx, int sy, int sz) {}

    private record Dims(long modified, long size, int[] d) {}

    /** 現在在哪個資料夾（相對 root，"" = 最上層） */
    static String cwd = "";
    private static List<Entry> list = List.of();
    private static long listedAt;
    private static boolean dirty = true;
    private static final Map<Path, Dims> DIMS = new HashMap<>();

    private SpLibrary() {}

    static Path root() { return FMLPaths.GAMEDIR.get().resolve("berry_sp_building"); }

    static Path dir() {
        Path r = root(), d = cwd.isEmpty() ? r : r.resolve(cwd).normalize();
        return d.startsWith(r) && Files.isDirectory(d) ? d : r;
    }

    static void changed() { dirty = true; }

    static List<Entry> entries() {
        long now = System.currentTimeMillis();
        if (dirty || now - listedAt > 2000) {
            dirty = false;
            listedAt = now;
            list = scan();
        }
        return list;
    }

    private static List<Entry> scan() {
        List<Entry> dirs = new ArrayList<>(), files = new ArrayList<>();
        try {
            Files.createDirectories(root());
            if (!Files.isDirectory(dir())) cwd = "";
            try (Stream<Path> s = Files.list(dir())) {
                for (Path p : (Iterable<Path>) s::iterator) {
                    String fn = p.getFileName().toString();
                    if (Files.isDirectory(p)) dirs.add(new Entry(fn, p, true, 0, 0, 0));
                    else if (fn.toLowerCase().endsWith(EXT)) {
                        int[] d = dims(p);
                        files.add(new Entry(fn.substring(0, fn.length() - EXT.length()), p, false,
                                d == null ? 0 : d[0], d == null ? 0 : d[1], d == null ? 0 : d[2]));
                    }
                }
            }
        } catch (IOException e) {
            return List.of();
        }
        Comparator<Entry> byName = Comparator.comparing(e -> e.name().toLowerCase());
        dirs.sort(byName);
        files.sort(byName);
        dirs.addAll(files);
        if (DIMS.size() > 256) DIMS.keySet().removeIf(p -> !Files.exists(p));
        return dirs;
    }

    private static int[] dims(Path p) {
        try {
            long m = Files.getLastModifiedTime(p).toMillis(), sz = Files.size(p);
            Dims c = DIMS.get(p);
            if (c != null && c.modified() == m && c.size() == sz) return c.d();
            int[] d;
            try (InputStream in = Files.newInputStream(p)) {
                d = SpClipIO.dims(in);
            }
            DIMS.put(p, new Dims(m, sz, d));
            return d;
        } catch (IOException e) {
            return null;
        }
    }

    // ── 資料夾切換 ──

    static void enter(Entry e) {
        if (!e.dir()) return;
        cwd = root().relativize(e.path()).toString().replace('\\', '/');
        changed();
    }

    static void up() {
        int i = cwd.lastIndexOf('/');
        cwd = i < 0 ? "" : cwd.substring(0, i);
        changed();
    }

    static Path parent() {
        Path d = dir();
        return d.equals(root()) ? null : d.getParent();
    }

    // ── 檔案動作：回傳 null = 成功，不然是一句錯誤訊息 ──

    /** 保險：只准動 berry_sp_building 裡面的東西（不能是它自己，更不能是外面的資料夾） */
    private static boolean inside(Path p) {
        Path r = root().toAbsolutePath().normalize(), q = p.toAbsolutePath().normalize();
        return q.startsWith(r) && !q.equals(r);
    }

    /** 目的地可以是 berry_sp_building 本身或裡面的資料夾 */
    private static boolean insideOrRoot(Path p) {
        return p.toAbsolutePath().normalize().startsWith(root().toAbsolutePath().normalize());
    }

    private static String outside() {
        return I18n.get("berry_sp_building.lib.outside");
    }

    /** 錯誤訊息：例外的種類 + 內容（之後好查） */
    static String why(Exception e) {
        String m = e.getMessage();
        return e.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }

    /** 要寫東西的資料夾（不存在就建起來，berry_sp_building 本身也是） */
    private static Path writeDir() throws IOException {
        Files.createDirectories(root());
        Path d = dir();
        if (!insideOrRoot(d)) throw new IOException(outside());
        Files.createDirectories(d);
        return d;
    }

    static String save(String name, SpClip c) {
        try {
            byte[] data = SpClipIO.encode(c);
            Path p = unique(writeDir(), clean(name), EXT);
            Files.write(p, data);
            changed();
            return null;
        } catch (IOException e) {
            return I18n.get("berry_sp_building.lib.save_failed", why(e));
        }
    }

    static byte[] read(Path p) throws IOException {
        if (Files.size(p) > MAX_FILE) throw new SpClipIO.ClipException("berry_sp_building.lib.file_too_large");
        return Files.readAllBytes(p);
    }

    static String newFolder(String name) {
        try {
            Files.createDirectory(unique(writeDir(), clean(name), ""));
            changed();
            return null;
        } catch (IOException e) {
            return I18n.get("berry_sp_building.lib.mkdir_failed", why(e));
        }
    }

    static String rename(Entry e, String name) {
        String n = clean(name);
        if (n.equals(e.name())) return null;
        if (!inside(e.path())) return outside();
        try {
            Files.move(e.path(), unique(e.path().getParent(), n, e.dir() ? "" : EXT));
            DIMS.remove(e.path());
            changed();
            return null;
        } catch (IOException ex) {
            return I18n.get("berry_sp_building.lib.rename_failed", why(ex));
        }
    }

    /** 搬進 destDir（同名就加數字）；資料夾不能搬進自己裡面 */
    static String move(Entry e, Path destDir) {
        if (destDir == null || destDir.equals(e.path().getParent())) return null;
        if (!inside(e.path()) || !insideOrRoot(destDir)) return outside();
        if (e.dir() && destDir.startsWith(e.path())) return I18n.get("berry_sp_building.lib.move_into_self");
        try {
            Files.move(e.path(), unique(destDir, e.name(), e.dir() ? "" : EXT));
            DIMS.remove(e.path());
            changed();
            return null;
        } catch (IOException ex) {
            return I18n.get("berry_sp_building.lib.move_failed", why(ex));
        }
    }

    /** 直接刪（資料夾連裡面一起），不問。只刪 berry_sp_building 裡面的；捷徑只刪捷徑本身，不會跟進去 */
    static String delete(Entry e) {
        if (!inside(e.path())) return outside();
        try (Stream<Path> s = Files.walk(e.path())) {
            List<Path> all = s.sorted(Comparator.reverseOrder()).toList();
            for (Path p : all) {
                if (!inside(p)) return outside();
                Files.deleteIfExists(p);
                DIMS.remove(p);
            }
            changed();
            return null;
        } catch (IOException ex) {
            changed();
            return I18n.get("berry_sp_building.lib.delete_failed", why(ex));
        }
    }

    /** 檔名不能有的字換成 _，太長截掉，空的 = 未命名 */
    static String clean(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(c < 32 || "\\/:*?\"<>|".indexOf(c) >= 0 ? '_' : c);
        }
        String r = b.toString().trim();
        while (r.endsWith(".")) r = r.substring(0, r.length() - 1).trim();
        if (r.length() > 60) r = r.substring(0, 60).trim();
        return r.isEmpty() ? I18n.get("berry_sp_building.lib.untitled") : r;
    }

    private static Path unique(Path dir, String base, String ext) {
        Path p = dir.resolve(base + ext);
        for (int i = 2; Files.exists(p); i++) p = dir.resolve(base + " (" + i + ")" + ext);
        return p;
    }
}
