package com.blackberry.spbuilding.edit;

import com.blackberry.spbuilding.SpBuilding;
import com.blackberry.spbuilding.network.SpClipUpload;
import com.blackberry.spbuilding.network.SpEditAction;
import com.blackberry.spbuilding.network.SpStatusPayload;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.Mth;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 編輯器的 server 端：收到動作 → 排進這個玩家的工作佇列 → 每 tick 用固定的時間預算慢慢放（大範圍不卡伺服器）。
 * 每個動作開始的那一刻才算要改哪些格（前面的動作放完才算，所以連續操作結果正確）。
 * 放方塊不觸發方塊更新（沙子不會掉、水不會流、不會掉落物）。復原 / 重做 / 剪貼簿都存在這裡。
 */
@EventBusSubscriber(modid = SpBuilding.MOD_ID)
public final class SpEditServer {

    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    /** 復原最多幾步、全部步驟加起來最多記幾格（超過就丟最舊的） */
    static final int MAX_STEPS = 64, MAX_SAVED = 2_000_000;
    static final int MAX_WIDTH = 64, MAX_BOX = 2_000_000, MAX_COPY = 1_048_576, MAX_FLOOD = 500_000, FLOOD_RADIUS = 96;
    /** 每 tick 最多花多少時間 / 改幾格 */
    static final long BUDGET_NS = 4_000_000L;
    static final int MAX_PER_TICK = 40_000, MAX_JOBS = 64;

    private static final int K_APPLY = 0, K_UNDO = 1, K_REDO = 2, K_COPY = 3;

    /** 復原的一步 */
    static final class Entry {
        final int stroke;
        final ResourceKey<Level> dim;
        final LongArrayList pos = new LongArrayList();
        final ArrayList<BlockState> before = new ArrayList<>(), after = new ArrayList<>();
        Entry(int stroke, ResourceKey<Level> dim) { this.stroke = stroke; this.dim = dim; }
    }

    static final class Job {
        final int kind;
        final SpEditAction a;
        final ServerLevel level0;
        boolean started, done;
        ServerLevel level;
        LongArrayList pos;
        ArrayList<BlockState> to;
        Entry entry;
        int idx, changed;
        String msgKey = "";
        List<String> msgArgs = List.of();
        Job(int kind, SpEditAction a, ServerLevel level) { this.kind = kind; this.a = a; this.level0 = level; }
        void msg(String key, Object... args) {
            this.msgKey = key;
            this.msgArgs = toArgs(args);
        }
    }

    static final class Session {
        final ArrayDeque<Entry> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
        final ArrayDeque<Job> jobs = new ArrayDeque<>();
        SpClip clip;
        int saved;
        /** 上傳中的存檔 */
        int upId = -1, upNext, upParts;
        long upAt;
        ByteArrayOutputStream up;
        /** 進編輯器前的遊戲模式（離開時切回去；null = 沒切過） */
        GameType before;
    }

    /** 上傳的存檔最多幾個位元組（壓縮後）與逾時時間 */
    static final int MAX_UPLOAD = 16 * 1024 * 1024;
    static final long UPLOAD_TIMEOUT_MS = 30_000L;

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static int rrCursor;

    private SpEditServer() {}

    // ── 收封包 ───────────────────────────────────────────────

    public static void handleAction(SpEditAction a, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer p)) return;
            Session s = SESSIONS.computeIfAbsent(p.getUUID(), k -> new Session());
            if (!p.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
                sendStatus(p, s, "berry_sp_building.msg.need_op");
                return;
            }
            switch (a.op()) {
                case SpEditAction.HELLO -> sendStatus(p, s, "");
                case SpEditAction.MODE -> {
                    if (a.special() == 1) enterEditor(p, s);
                    else leaveEditor(p, s);
                }
                case SpEditAction.CANCEL -> {
                    int left = pending(s);
                    cancelJobs(s);
                    if (left > 0) sendStatus(p, s, "berry_sp_building.msg.stopped", left);
                    else sendStatus(p, s, "");
                }
                default -> {
                    if (s.jobs.size() >= MAX_JOBS) {
                        sendStatus(p, s, "berry_sp_building.msg.too_many_jobs");
                        return;
                    }
                    int kind = switch (a.op()) {
                        case SpEditAction.UNDO -> K_UNDO;
                        case SpEditAction.REDO -> K_REDO;
                        case SpEditAction.COPY -> K_COPY;
                        default -> K_APPLY;
                    };
                    s.jobs.addLast(new Job(kind, a, p.level()));
                }
            }
        });
    }

    /** 中止目前佇列並妥善保留已執行的復原 / 重做狀態，避免 Entry 遺失或 saved 計數漂移 */
    private static void cancelJobs(Session s) {
        Job cur = s.jobs.peekFirst();
        if (cur != null && cur.started && !cur.done && cur.entry != null) {
            Entry en = cur.entry;
            int total = en.pos.size();
            switch (cur.kind) {
                case K_UNDO -> {
                    // [0 .. cur.idx] 還沒復原，[cur.idx+1 .. total-1] 已經復原
                    if (cur.idx >= 0) s.undo.addLast(slice(en, 0, cur.idx + 1));
                    if (cur.idx + 1 < total) s.redo.addLast(slice(en, cur.idx + 1, total));
                }
                case K_REDO -> {
                    // [0 .. cur.idx-1] 已經重做，[cur.idx .. total-1] 還沒重做
                    if (cur.idx > 0) s.undo.addLast(slice(en, 0, cur.idx));
                    if (cur.idx < total) s.redo.addLast(slice(en, cur.idx, total));
                }
                case K_APPLY -> {
                    if (en.pos.isEmpty()) s.undo.removeLastOccurrence(en);
                }
                default -> { }
            }
        }
        s.jobs.clear();
        s.up = null;
        recountSaved(s);
        trim(s);
    }

    private static Entry slice(Entry src, int from, int to) {
        Entry out = new Entry(src.stroke, src.dim);
        for (int i = from; i < to; i++) {
            out.pos.add(src.pos.getLong(i));
            out.before.add(src.before.get(i));
            out.after.add(src.after.get(i));
        }
        return out;
    }

    private static void recountSaved(Session s) {
        int n = 0;
        for (Entry en : s.undo) n += en.pos.size();
        for (Entry en : s.redo) n += en.pos.size();
        s.saved = n;
    }

    /** client 把存檔上傳成剪貼簿（切成好幾份照順序來） */
    public static void handleUpload(SpClipUpload u, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer p)) return;
            Session s = SESSIONS.computeIfAbsent(p.getUUID(), k -> new Session());
            if (!p.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
                if (u.part() == 0) sendStatus(p, s, "berry_sp_building.msg.need_op");
                return;
            }
            if (u.part() == 0) {
                s.upId = u.id();
                s.upNext = 0;
                s.upParts = u.parts();
                s.upAt = System.currentTimeMillis();
                s.up = new ByteArrayOutputStream();
            }
            if (s.up == null || u.id() != s.upId || u.part() != s.upNext || u.parts() != s.upParts) return;
            if (s.up.size() + u.data().length > MAX_UPLOAD) {
                s.up = null;
                sendStatus(p, s, "berry_sp_building.msg.upload_too_large");
                return;
            }
            s.upAt = System.currentTimeMillis();
            s.up.write(u.data(), 0, u.data().length);
            s.upNext++;
            if (s.upNext < u.parts()) return;
            byte[] all = s.up.toByteArray();
            s.up = null;
            try {
                s.clip = SpClipIO.decode(all, MAX_COPY);
                sendStatus(p, s, "");
            } catch (SpClipIO.ClipException ex) {
                sendStatus(p, s, ex.key, (Object[]) ex.args);
            } catch (Exception ex) {
                sendStatus(p, s, "berry_sp_building.msg.read_failed", ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            }
        });
    }

    // ── 每 tick ───────────────────────────────────────────────

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post e) {
        if (SESSIONS.isEmpty()) return;
        MinecraftServer server = e.getServer();
        long nowMs = System.currentTimeMillis();
        List<Map.Entry<UUID, Session>> active = new ArrayList<>();
        for (Map.Entry<UUID, Session> en : SESSIONS.entrySet()) {
            Session s = en.getValue();
            if (s.up != null && nowMs - s.upAt > UPLOAD_TIMEOUT_MS) s.up = null;
            if (!s.jobs.isEmpty()) active.add(en);
        }
        if (active.isEmpty()) return;

        int count = active.size();
        int startIdx = Math.floorMod(rrCursor++, count);
        long totalEnd = System.nanoTime() + BUDGET_NS;
        int totalBudget = MAX_PER_TICK;

        for (int k = 0; k < count; k++) {
            long now = System.nanoTime();
            if (totalBudget <= 0 || now >= totalEnd) break;
            Map.Entry<UUID, Session> en = active.get((startIdx + k) % count);
            Session s = en.getValue();
            ServerPlayer p = server.getPlayerList().getPlayer(en.getKey());
            if (p == null) {
                cancelJobs(s);
                continue;
            }
            int remainingPlayers = count - k;
            long sliceEnd = now + Math.max(250_000L, (totalEnd - now) / remainingPlayers);
            int[] budget = {Math.max(1, totalBudget / remainingPlayers)};
            int initialBudget = budget[0];
            String msgKey = null;
            List<String> msgArgs = List.of();
            boolean sliceOut = false;
            while (!s.jobs.isEmpty() && !sliceOut) {
                Job j = s.jobs.peekFirst();
                if (!j.started) start(server, s, j);
                if (!j.done) step(s, j, sliceEnd, budget);
                if (j.done) {
                    s.jobs.pollFirst();
                    finish(s, j);
                    if (!j.msgKey.isEmpty()) {
                        msgKey = j.msgKey;
                        msgArgs = j.msgArgs;
                    }
                } else {
                    sliceOut = true;
                }
            }
            totalBudget -= (initialBudget - budget[0]);
            if (msgKey != null || s.jobs.isEmpty() || server.getTickCount() % 10 == 0) {
                sendStatusList(p, s, msgKey == null ? "" : msgKey, msgKey == null ? List.of() : msgArgs);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        Session s = SESSIONS.remove(e.getEntity().getUUID());
        // 編輯器開著就離線：先切回原本的模式（不然下次進來還是觀察者）
        if (s != null && e.getEntity() instanceof ServerPlayer p) leaveEditor(p, s);
    }

    /** 進編輯器：記住現在的模式，切成觀察者（本來就是觀察者就不動、離開也不切） */
    private static void enterEditor(ServerPlayer p, Session s) {
        GameType now = p.gameMode.getGameModeForPlayer();
        if (s.before != null || now == GameType.SPECTATOR) return;
        s.before = now;
        p.setGameMode(GameType.SPECTATOR);
    }

    /** 離開編輯器：還是觀察者的話切回進來前的模式（中途自己改過模式就不動） */
    private static void leaveEditor(ServerPlayer p, Session s) {
        GameType back = s.before;
        s.before = null;
        if (back != null && p.gameMode.getGameModeForPlayer() == GameType.SPECTATOR) p.setGameMode(back);
    }

    @SubscribeEvent
    public static void onStopped(ServerStoppedEvent e) {
        SESSIONS.clear();
    }

    // ── 工作開始：算要改哪些格 ─────────────────────────────────

    private static void start(MinecraftServer server, Session s, Job j) {
        j.started = true;
        switch (j.kind) {
            case K_UNDO -> {
                Entry en = s.undo.pollLast();
                if (en == null) {
                    j.done = true;
                    j.msg("berry_sp_building.msg.nothing_undo");
                    return;
                }
                j.level = server.getLevel(en.dim);
                if (j.level == null) {
                    s.saved = Math.max(0, s.saved - en.pos.size());
                    j.done = true;
                    return;
                }
                j.entry = en;
                j.idx = en.pos.size() - 1;
            }
            case K_REDO -> {
                Entry en = s.redo.pollLast();
                if (en == null) {
                    j.done = true;
                    j.msg("berry_sp_building.msg.nothing_redo");
                    return;
                }
                j.level = server.getLevel(en.dim);
                if (j.level == null) {
                    s.saved = Math.max(0, s.saved - en.pos.size());
                    j.done = true;
                    return;
                }
                j.entry = en;
                j.idx = 0;
            }
            case K_COPY -> {
                j.done = true;
                BlockPos a = BlockPos.of(j.a.a()), b = BlockPos.of(j.a.b());
                if (SpClip.volume(a, b) > MAX_COPY) {
                    j.msg("berry_sp_building.msg.range_too_large", MAX_COPY);
                    return;
                }
                s.clip = SpClip.read(j.level0, a, b);
                j.msg("berry_sp_building.msg.copied", s.clip.sx, s.clip.sy, s.clip.sz, s.clip.nonAir);
            }
            default -> {
                j.level = j.level0;
                j.pos = new LongArrayList();
                j.to = new ArrayList<>();
                boolean ok = collect(s, j);
                if (!ok || j.pos.isEmpty()) {
                    j.done = true;
                    if (j.msgKey.isEmpty()) j.msg("berry_sp_building.msg.no_changes");
                    return;
                }
                Entry last = s.undo.peekLast();
                int stroke = j.a.stroke();
                if (stroke != 0 && last != null && last.stroke == stroke && last.dim == j.level.dimension()
                        && s.redo.isEmpty() && last.pos.size() < MAX_SAVED / 2) {
                    j.entry = last;
                } else {
                    j.entry = new Entry(stroke, j.level.dimension());
                    s.undo.addLast(j.entry);
                }
                dropRedo(s);
            }
        }
    }

    private static void dropRedo(Session s) {
        for (Entry en : s.redo) s.saved -= en.pos.size();
        s.redo.clear();
    }

    /** 照動作算出「哪一格 → 變成什麼」；回傳 false = 失敗（訊息已設在 j） */
    private static boolean collect(Session s, Job j) {
        SpEditAction a = j.a;
        ServerLevel lvl = j.level;
        BlockState sel = Block.stateById(a.state());
        if (sel == null) sel = AIR;
        switch (a.op()) {
            case SpEditAction.BRUSH -> {
                int w = Math.max(1, Math.min(MAX_WIDTH, a.size()));
                int h = Math.max(1, Math.min(MAX_WIDTH, a.height()));
                BlockPos c = BlockPos.of(a.a());
                int lo = SpShape.lo(w), hi = SpShape.hi(w);
                BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
                for (int dy = SpShape.lo(h); dy <= SpShape.hi(h); dy++) {
                    for (int dz = lo; dz <= hi; dz++) {
                        for (int dx = lo; dx <= hi; dx++) {
                            if (!SpShape.inside(a.shape(), w, h, dx, dy, dz)) continue;
                            consider(lvl, m, c.getX() + dx, c.getY() + dy, c.getZ() + dz, a, sel, j);
                        }
                    }
                }
            }
            case SpEditAction.BOX -> {
                BlockPos p1 = BlockPos.of(a.a()), p2 = BlockPos.of(a.b());
                if (SpClip.volume(p1, p2) > MAX_BOX) {
                    j.msg("berry_sp_building.msg.range_too_large", MAX_BOX);
                    return false;
                }
                BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
                for (int y = Math.min(p1.getY(), p2.getY()); y <= Math.max(p1.getY(), p2.getY()); y++) {
                    for (int z = Math.min(p1.getZ(), p2.getZ()); z <= Math.max(p1.getZ(), p2.getZ()); z++) {
                        for (int x = Math.min(p1.getX(), p2.getX()); x <= Math.max(p1.getX(), p2.getX()); x++) {
                            consider(lvl, m, x, y, z, a, sel, j);
                        }
                    }
                }
            }
            case SpEditAction.SHAPE -> {
                BlockPos p1 = BlockPos.of(a.a()), p2 = BlockPos.of(a.b());
                if (SpClip.volume(p1, p2) > MAX_BOX) {
                    j.msg("berry_sp_building.msg.shape_too_large", MAX_BOX);
                    return false;
                }
                int x0 = Math.min(p1.getX(), p2.getX()), y0 = Math.min(p1.getY(), p2.getY()), z0 = Math.min(p1.getZ(), p2.getZ());
                int sx = Math.abs(p1.getX() - p2.getX()) + 1, sy = Math.abs(p1.getY() - p2.getY()) + 1, sz = Math.abs(p1.getZ() - p2.getZ()) + 1;
                int form = Math.clamp(a.shape(), SpShape.F_BOX, SpShape.F_BALL), axis = Math.clamp(a.mirror(), 0, 2);
                boolean hollow = a.rot() == 1;
                BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
                for (int y = 0; y < sy; y++) {
                    for (int z = 0; z < sz; z++) {
                        for (int x = 0; x < sx; x++) {
                            if (!SpShape.form(form, axis, hollow, sx, sy, sz, x, y, z)) continue;
                            consider(lvl, m, x0 + x, y0 + y, z0 + z, a, sel, j);
                        }
                    }
                }
            }
            case SpEditAction.FLOOD -> {
                return flood(lvl, a, sel, j);
            }
            case SpEditAction.PASTE -> {
                SpClip clip = s.clip;
                if (clip == null) {
                    j.msg("berry_sp_building.msg.no_clipboard");
                    return false;
                }
                SpTransform t = new SpTransform(clip.sx, clip.sy, clip.sz, a.rot(), a.mirror());
                BlockPos at = BlockPos.of(a.a());
                boolean withAir = a.special() == 1;
                BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
                for (int y = 0; y < clip.sy; y++) {
                    for (int z = 0; z < clip.sz; z++) {
                        for (int x = 0; x < clip.sx; x++) {
                            BlockState st = clip.get(x, y, z);
                            if (st.isAir() && !withAir) continue;
                            int wx = at.getX() + t.offX(t.rx(x, z)), wy = at.getY() + y, wz = at.getZ() + t.offZ(t.rz(x, z));
                            m.set(wx, wy, wz);
                            if (lvl.isOutsideBuildHeight(m) || !lvl.isLoaded(m)) continue;
                            j.pos.add(BlockPos.asLong(wx, wy, wz));
                            j.to.add(t.state(st));
                        }
                    }
                }
            }
            default -> {
                j.msg("berry_sp_building.msg.unknown_action");
                return false;
            }
        }
        return true;
    }

    private static void consider(ServerLevel lvl, BlockPos.MutableBlockPos m, int x, int y, int z, SpEditAction a, BlockState sel, Job j) {
        m.set(x, y, z);
        if (lvl.isOutsideBuildHeight(m) || !lvl.isLoaded(m)) return;
        if (!SpShape.keep(a.seed(), x, y, z, a.density())) return;
        BlockState to = SpShape.target(lvl, m, lvl.getBlockState(m), a.special(), a.erase(), sel);
        if (to == null) return;
        j.pos.add(BlockPos.asLong(x, y, z));
        j.to.add(to);
    }

    /**
     * 油漆桶：從點到的方塊開始，找相連的同一種方塊（特殊 = 表面 → 只走露在外面的）。
     * 覆蓋 → 改的是這片方塊「上面那一格」（例如整片草地上種花 / 擦掉整片草地上的植物）。
     */
    private static boolean flood(ServerLevel lvl, SpEditAction a, BlockState sel, Job j) {
        BlockPos start = BlockPos.of(a.a());
        BlockState first = lvl.getBlockState(start);
        if (first.isAir()) {
            j.msg("berry_sp_building.msg.clicked_air");
            return false;
        }
        Block kind = first.getBlock();
        boolean surfaceOnly = a.special() == SpShape.SURFACE;
        LongOpenHashSet seen = new LongOpenHashSet();
        LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
        LongArrayList region = new LongArrayList();
        seen.add(start.asLong());
        queue.enqueue(start.asLong());
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        while (!queue.isEmpty()) {
            long l = queue.dequeueLong();
            region.add(l);
            if (region.size() > MAX_FLOOD) {
                j.msg("berry_sp_building.msg.flood_too_large", MAX_FLOOD);
                return false;
            }
            int x = BlockPos.getX(l), y = BlockPos.getY(l), z = BlockPos.getZ(l);
            for (Direction d : Direction.values()) {
                int nx = x + d.getStepX(), ny = y + d.getStepY(), nz = z + d.getStepZ();
                if (Math.abs(nx - start.getX()) > FLOOD_RADIUS || Math.abs(ny - start.getY()) > FLOOD_RADIUS
                        || Math.abs(nz - start.getZ()) > FLOOD_RADIUS) continue;
                long nl = BlockPos.asLong(nx, ny, nz);
                if (seen.contains(nl)) continue;
                m.set(nx, ny, nz);
                if (lvl.isOutsideBuildHeight(m) || !lvl.isLoaded(m)) continue;
                if (lvl.getBlockState(m).getBlock() != kind) continue;
                if (surfaceOnly && !SpShape.exposed(lvl, m)) continue;
                seen.add(nl);
                queue.enqueue(nl);
            }
        }
        boolean cover = a.special() == SpShape.COVER;
        for (int i = 0; i < region.size(); i++) {
            long l = region.getLong(i);
            int x = BlockPos.getX(l), y = BlockPos.getY(l) + (cover ? 1 : 0), z = BlockPos.getZ(l);
            if (!SpShape.keep(a.seed(), x, y, z, a.density())) continue;
            m.set(x, y, z);
            if (lvl.isOutsideBuildHeight(m)) continue;
            BlockState now = lvl.getBlockState(m);
            BlockState to;
            if (cover) to = a.erase() ? (now.isAir() ? null : AIR) : (SpShape.open(now) ? sel : null);
            else to = a.erase() ? AIR : sel;
            if (to == null || to == now) continue;
            j.pos.add(BlockPos.asLong(x, y, z));
            j.to.add(to);
        }
        return true;
    }

    // ── 一點一點放 ───────────────────────────────────────────

    private static void step(Session s, Job j, long end, int[] budget) {
        ServerLevel lvl = j.level;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int it = 0;
        while (true) {
            if (budget[0] <= 0 || ((++it & 255) == 0 && System.nanoTime() > end)) return;
            long l;
            BlockState to;
            switch (j.kind) {
                case K_UNDO -> {
                    if (j.idx < 0) { j.done = true; return; }
                    l = j.entry.pos.getLong(j.idx);
                    to = j.entry.before.get(j.idx);
                    j.idx--;
                }
                case K_REDO -> {
                    if (j.idx >= j.entry.pos.size()) { j.done = true; return; }
                    l = j.entry.pos.getLong(j.idx);
                    to = j.entry.after.get(j.idx);
                    j.idx++;
                }
                default -> {
                    if (j.idx >= j.pos.size()) { j.done = true; return; }
                    l = j.pos.getLong(j.idx);
                    to = j.to.get(j.idx);
                    j.idx++;
                }
            }
            m.set(BlockPos.getX(l), BlockPos.getY(l), BlockPos.getZ(l));
            if (!lvl.isLoaded(m)) continue;
            BlockState old = lvl.getBlockState(m);
            if (old == to) continue;
            lvl.setBlock(m, to, FLAGS);
            budget[0]--;
            j.changed++;
            if (j.kind == K_APPLY) {
                j.entry.pos.add(l);
                j.entry.before.add(old);
                j.entry.after.add(to);
                s.saved++;
            }
        }
    }

    private static void finish(Session s, Job j) {
        switch (j.kind) {
            case K_UNDO -> {
                if (j.entry == null) return;
                s.redo.addLast(j.entry);
                if (j.msgKey.isEmpty()) j.msg("berry_sp_building.msg.undone", j.changed);
            }
            case K_REDO -> {
                if (j.entry == null) return;
                s.undo.addLast(j.entry);
                if (j.msgKey.isEmpty()) j.msg("berry_sp_building.msg.redone", j.changed);
            }
            case K_APPLY -> {
                if (j.entry != null && j.entry.pos.isEmpty()) {
                    s.undo.removeLastOccurrence(j.entry);
                }
                if (j.msgKey.isEmpty() && j.changed >= 2000) j.msg("berry_sp_building.msg.changed", j.changed);
            }
            default -> { }
        }
        trim(s);
    }

    /** 超過步數 / 總格數 → 丟最舊的（正在寫的那一步不丟） */
    private static void trim(Session s) {
        Job cur = s.jobs.peekFirst();
        Entry keep = cur == null ? null : cur.entry;
        while ((s.undo.size() > MAX_STEPS || s.saved > MAX_SAVED) && !s.undo.isEmpty() && s.undo.peekFirst() != keep) {
            s.saved -= s.undo.pollFirst().pos.size();
        }
        while (s.saved > MAX_SAVED && !s.redo.isEmpty()) {
            s.saved -= s.redo.pollFirst().pos.size();
        }
    }

    // ── 狀態 ─────────────────────────────────────────────────

    private static int pending(Session s) {
        int n = 0;
        for (Job j : s.jobs) {
            if (!j.started) continue;
            switch (j.kind) {
                case K_UNDO -> n += Math.max(0, j.idx + 1);
                case K_REDO -> n += j.entry == null ? 0 : Math.max(0, j.entry.pos.size() - j.idx);
                case K_APPLY -> n += j.pos == null ? 0 : Math.max(0, j.pos.size() - j.idx);
                default -> { }
            }
        }
        return n;
    }

    private static List<String> toArgs(Object... args) {
        if (args == null || args.length == 0) return List.of();
        List<String> out = new ArrayList<>(args.length);
        for (Object o : args) out.add(String.valueOf(o));
        return out;
    }

    private static void sendStatus(ServerPlayer p, Session s, String msgKey, Object... args) {
        sendStatusList(p, s, msgKey, toArgs(args));
    }

    private static void sendStatusList(ServerPlayer p, Session s, String msgKey, List<String> msgArgs) {
        SpClip c = s.clip;
        int waiting = s.jobs.size() - (s.jobs.isEmpty() || !s.jobs.peekFirst().started ? 0 : 1);
        int pend = pending(s) + waiting;
        PacketDistributor.sendToPlayer(p, new SpStatusPayload(s.undo.size(), s.redo.size(), pend,
                c == null ? 0 : c.sx, c == null ? 0 : c.sy, c == null ? 0 : c.sz, msgKey, msgArgs));
    }
}
