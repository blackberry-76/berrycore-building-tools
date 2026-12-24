package com.blackberry.spbuilding.client;

import com.blackberry.spbuilding.edit.SpClip;
import com.blackberry.spbuilding.edit.SpClipIO;
import com.blackberry.spbuilding.edit.SpShape;
import com.blackberry.spbuilding.edit.SpTransform;
import com.blackberry.spbuilding.network.SpClipUpload;
import com.blackberry.spbuilding.network.SpEditAction;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.BlockModelRenderState;
import net.minecraft.client.renderer.block.model.BlockDisplayContext;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 建圖編輯器畫面（按 B 打開）。遊戲不會暫停，畫面後面就是世界：
 *   WASD / 空白 / Shift 飛（Shift+WASD = 只平移、不往下）、Ctrl 加速、按住右鍵拖 = 轉視角、右鍵點一下 = 取消、左鍵 = 用現在的工具。
 *   俯瞰（V）= 鏡頭拉到玩家後上方（SpCameraMixin），滾輪拉遠拉近。
 * 版面照對話編輯器：上排 = 工具 + 畫 / 擦 + 復原重做 + 完成；左邊 = 這個工具的設定；
 * 下面 = 現在的方塊 + 最近用過的 9 個 + 「分類」；分類 = 右邊滑出來的側欄（左欄模組、上面分頁、方塊格子、搜尋）；最下面藍色狀態列。
 * 右邊 = 「存檔」欄（SpLibrary）：存選取、資料夾、拖來拖去、拖進垃圾桶刪掉、點一下拿出來貼。
 * 設定是 static：關掉再開會留著。
 */
public final class SpEditorScreen extends Screen {

    static final int T_BRUSH = 0, T_FILL = 1, T_PILLAR = 2, T_SELECT = 3, T_PASTE = 4, T_PICK = 5, T_SHAPE = 6;
    private static final String[] TOOL_NAME_KEYS = {"tool.brush", "tool.fill", "tool.pillar", "tool.select", "tool.paste", "tool.pick", "tool.shape"};
    private static final String[] TOOL_KEYS = {"1", "2", "3", "4", "5", "6", "7"};
    private static final String[] SHAPE_NAME_KEYS = {"shape.cube", "shape.sphere", "shape.cylinder"};
    /** 形狀放置的形狀：地板、牆面 = 「單面」（一格厚） */
    private static final int S_FLOOR = 0, S_WALL = 1, S_BOX = 2, S_CIRC = 3, S_BALL = 4;
    private static final String[] FORM_NAME_KEYS = {"form.floor", "form.wall", "form.box", "form.circle", "form.ball"};
    private static final String[] DIR_NAME_KEYS = {"dir.flat", "dir.vertical"};
    /** 圓形 / 球體的半徑上限（球 125³ 還在 server 的 2,000,000 格內） */
    private static final int MAX_R = 62;
    private static final String[] SPECIAL_NAME_KEYS = {"special.solid", "special.paint", "special.surface", "special.cover"};
    private static final String[][] SPECIAL_HINT_KEYS = {
            {"hint.special.solid.draw", "hint.special.solid.erase"},
            {"hint.special.paint.draw", "hint.special.paint.erase"},
            {"hint.special.surface.draw", "hint.special.surface.erase"},
            {"hint.special.cover.draw", "hint.special.cover.erase"},
    };
    private static final String[][] FLOOD_HINT_KEYS = {
            {"hint.flood.solid.draw", "hint.flood.solid.erase"},
            {"hint.flood.paint.draw", "hint.flood.paint.erase"},
            {"hint.flood.surface.draw", "hint.flood.surface.erase"},
            {"hint.flood.cover.draw", "hint.flood.cover.erase"},
    };

    private static String tr(String key, Object... args) {
        return I18n.get("berry_sp_building." + key, args);
    }

    private static String[] trAll(String... keys) {
        String[] out = new String[keys.length];
        for (int i = 0; i < keys.length; i++) out[i] = tr(keys[i]);
        return out;
    }
    private static final int MAX_WIDTH = 64, RECENT = 9, GHOST_MAX = 8000, CLIENT_CLIP_MAX = 262_144, LOAD_MAX = 1_048_576;
    private static final double RANGE = 512.0;

    // ── 設定（關掉再開會留著）─────────────────────────────────
    static int tool = T_BRUSH, shape = SpShape.SPHERE, special = SpShape.SOLID, size = 5, density = 100, fillMode;
    /** 筆刷高度（「寬高一起調」時不用，高 = 寬） */
    static int sizeY = 5;
    static boolean erase, pasteAir, linkH = true, pillarRound = true, autoOrient = true;
    static int rot, mirror;
    static BlockState current = Blocks.STONE.defaultBlockState();
    static final List<BlockState> recent = new ArrayList<>();
    private static boolean recentLoaded;
    static BlockPos selA, selB, boxA;
    /** 框選填滿的第 2 步（對角，高度跟 boxA 一樣）和第 3 步的頂（或底）那一層 */
    static BlockPos boxB;
    static int boxTop;
    static boolean boxManual;
    /** 形狀放置：shForm = S_*、shDir = 圓形平放 / 直立、空心 */
    static int shForm, shDir;
    static boolean shHollow;
    /** 形狀放置的步驟：shA = 第 1 點（角或中心）、shB = 第 2 步定下來的點（圓形 = 中心）、shR = 半徑、shTop = 第 3 步的高度 */
    static BlockPos shA, shB;
    static int shR, shTop;
    static boolean shManual;
    /** 第 2 步滑鼠現在指的格子 / 半徑（每幀算） */
    private static BlockPos shLive;
    private static int shLiveR;
    /** 直立的圓形：圓面朝哪一軸（0 X、2 Z，跟著你看的方向） */
    private static int shLiveAxis = 2;
    /** 憑空放：滑鼠沒指到方塊時，放置點在玩家前面幾格（Alt+滾輪調）；hoverAir = 現在指的是空中那一點 */
    static int airDist = 8;
    /** 憑空放的開關（G / 上排「憑空」，預設關：關的時候指不到方塊就不放，免得亂畫） */
    static boolean airOn;
    private static boolean hoverAir;
    /** 俯瞰：鏡頭在玩家後面幾格（camDist = 要的，camDistNow = 補間中的，SpCameraMixin 用） */
    static boolean overview = true;
    static float camDist = 24f;
    static float camDistNow;
    /** 預覽用的剪貼簿（client 自己從世界讀的，server 那份才是真的貼上用的） */
    static SpClip clip;
    static boolean drawerOpen;
    static int modSel, groupSel;
    static String search = "";
    static float gridScroll, modScroll, tabScroll;
    private static int strokeCounter = 1, uploadCounter;
    /** 右鍵取消貼上時回到哪個工具 */
    static int pasteReturn = T_SELECT;
    /** 存檔欄：開 / 收、捲到哪 */
    static boolean libOpen = true;
    static float libScroll;

    // ── 貼上預覽的快取 ─────────────────────────────────────────
    private static SpClip gClip;
    private static int gRot = -1, gMirror = -1, gCount, gNx, gNz;
    private static int[] gx = new int[0], gy = new int[0], gz = new int[0];
    private static BlockState[] gs = new BlockState[0];

    // ── 這個畫面 ────────────────────────────────────────────────
    private record Hit(float x, float y, float w, float h, Runnable act) {
        boolean in(double mx, double my) { return mx >= x && my >= y && mx < x + w && my < y + h; }
    }

    private final List<Hit> hits = new ArrayList<>();
    private List<Hit> lastHits = List.of();
    private boolean opened, prevHideGui, help, searchFocus;
    private float drawerT, helpT, panelH = 120f, panelHTarget = 120f;
    private long lastFrame;
    private BlockHitResult hover;
    private BlockPos target;
    private boolean leftDown;
    private int stroke;
    private long strokeSeed;
    private BlockPos lastStrokePos;
    private long lastStrokeAt;
    private int sliderDrag;
    private final float[][] sliderGeo = new float[4][2];
    private float prevFlySpeed = -1f;
    // 柱子：按住的時候從哪一格開始、蓋到哪一層（水平位置鎖在 pillarBase，不會歪）
    private BlockPos pillarBase;
    private int pillarTop;
    // 右鍵：按下的位置、有沒有拖動（沒拖 = 點一下 = 取消）
    private boolean rightDown, rightMoved;
    private double rightX, rightY;
    // 存檔欄
    private record Drop(float x, float y, float w, float h, Path dest, boolean trash) {
        boolean in(double mx, double my) { return mx >= x && my >= y && mx < x + w && my < y + h; }
    }
    private record Row(float x, float y, float w, float h, SpLibrary.Entry e) {
        boolean in(double mx, double my) { return mx >= x && my >= y && mx < x + w && my < y + h; }
    }
    private final List<Drop> drops = new ArrayList<>();
    private List<Drop> lastDrops = List.of();
    private final List<Row> rowGeo = new ArrayList<>();
    private List<Row> lastRowGeo = List.of();
    private SpLibrary.Entry libPress;
    private boolean libDragging;
    private double libPressX, libPressY;
    /** 打名字：0 = 沒有、1 = 存選取、2 = 新資料夾、3 = 改名 */
    private int nameMode;
    private String nameText = "";
    private SpLibrary.Entry nameEntry;
    private SpClip nameClip;
    private float listX, listY, listW, listH, barRight, barTop, topY = 32f;
    private double clickX, clickY;
    private List<Component> tip;
    private float gridX, gridY, gridW, gridH, modX, modY, modW, modH, tabX, tabY, tabW, tabH;
    private boolean gridVisible;

    public SpEditorScreen() {
        super(Component.translatable("berry_sp_building.title"));
    }

    // ── 開 / 關 ─────────────────────────────────────────────────

    @Override
    protected void init() {
        if (opened) return;
        opened = true;
        Minecraft mc = Minecraft.getInstance();
        prevHideGui = mc.gui.hud.isHidden();
        if (!prevHideGui) mc.gui.hud.toggle();
        loadRecent();
        SpBlockCatalog.ensure();
        LocalPlayer p = mc.player;
        if (p != null) {
            if (p.getAbilities().mayfly && !p.getAbilities().flying) {
                p.getAbilities().flying = true;
                p.onUpdateAbilities();
            }
        }
        camDistNow = 0f;
        if (overview) setOverview(true);
        ClientPacketDistributor.sendToServer(SpEditAction.simple(SpEditAction.HELLO));
        // 進編輯器切成觀察者（穿牆、不會被打），關掉時 server 切回原本的模式
        ClientPacketDistributor.sendToServer(SpEditAction.mode(true));
    }

    private static void setOverview(boolean on) {
        overview = on;
        LocalPlayer p = Minecraft.getInstance().player;
        // 剛切到俯瞰時如果是平視，往下看一點，不然鏡頭在背後只看得到自己的頭
        if (on && p != null && p.getXRot() < 30f) p.setXRot(45f);
    }

    static int brushH() { return linkH ? size : sizeY; }

    @Override
    public void removed() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui.hud.isHidden() != prevHideGui) mc.gui.hud.toggle();
        for (KeyMapping k : walkKeys(mc)) k.setDown(false);
        if (prevFlySpeed >= 0 && mc.player != null) mc.player.getAbilities().setFlyingSpeed(prevFlySpeed);
        saveRecent();
        // 斷線 / 換世界時已經沒有連線：server 在玩家離線時自己切回去
        if (mc.getConnection() != null) ClientPacketDistributor.sendToServer(SpEditAction.mode(false));
        super.removed();
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void extractBackground(GuiGraphicsExtractor g) {
        // 不要變暗 / 模糊：後面就是要編輯的世界
    }

    /** 換世界時清掉跟世界有關的東西（並釋放鬼影快取陣列防記憶體殘留） */
    static void resetWorldState() {
        selA = selB = boxA = boxB = shA = shB = shLive = null;
        clip = null;
        gClip = null;
        gRot = -1;
        gMirror = -1;
        gCount = 0;
        gx = new int[0];
        gy = new int[0];
        gz = new int[0];
        gs = new BlockState[0];
    }

    @Override
    public void tick() {
        Minecraft mc = Minecraft.getInstance();
        boolean free = !searchFocus && nameMode == 0;
        // Shift+WASD = 平移：照鏡頭方向水平移動、高度不變、速度固定（不經過原版的飛行，所以 Shift 不會往下）。只按 Shift 還是往下飛
        int fwd = (physDown(mc.options.keyUp) ? 1 : 0) - (physDown(mc.options.keyDown) ? 1 : 0);
        int side = (physDown(mc.options.keyLeft) ? 1 : 0) - (physDown(mc.options.keyRight) ? 1 : 0);
        boolean panning = free && physDown(mc.options.keyShift) && (fwd != 0 || side != 0);
        for (KeyMapping k : walkKeys(mc)) {
            boolean walkKey = k == mc.options.keyShift || k == mc.options.keyUp || k == mc.options.keyDown
                    || k == mc.options.keyLeft || k == mc.options.keyRight;
            k.setDown(free && physDown(k) && !(panning && walkKey));
        }
        if (panning && mc.player != null) {
            LocalPlayer pl = mc.player;
            float yaw = pl.getYRot() * Mth.DEG_TO_RAD;
            double fx = -Mth.sin(yaw), fz = Mth.cos(yaw);
            double vx = fx * fwd + fz * side, vz = fz * fwd - fx * side;
            double len = Math.sqrt(vx * vx + vz * vz);
            double speed = Math.clamp(0.25 + camDistNow / 80.0, 0.25, 1.5) * (physDown(mc.options.keySprint) ? 2.0 : 1.0);
            Vec3 dm = pl.getDeltaMovement();
            pl.setDeltaMovement(vx / len * speed, pl.getAbilities().flying ? 0.0 : dm.y, vz / len * speed);
        }
        // 俯瞰拉越遠飛越快（最多 3 倍），關掉編輯器時還原
        LocalPlayer p = mc.player;
        if (p != null) {
            if (prevFlySpeed < 0) prevFlySpeed = p.getAbilities().getFlyingSpeed();
            float mul = overview ? Math.clamp(1f + camDistNow / 32f, 1f, 3f) : 1f;
            p.getAbilities().setFlyingSpeed(prevFlySpeed * mul);
        }
    }

    /** 這個鍵現在實體上有沒有按著（編輯器開著時原版不會更新按鍵狀態，自己讀） */
    private static boolean physDown(KeyMapping k) {
        InputConstants.Key key = k.getKey();
        return key.getType() == InputConstants.Type.KEYBOARD
                && InputConstants.isKeyDown(key.getValue());
    }

    private static boolean hasAltDown() { return Minecraft.getInstance().hasAltDown(); }
    private static boolean hasShiftDown() { return Minecraft.getInstance().hasShiftDown(); }
    private static boolean hasControlDown() { return Minecraft.getInstance().hasControlDown(); }

    private static KeyMapping[] walkKeys(Minecraft mc) {
        return new KeyMapping[]{mc.options.keyUp, mc.options.keyDown, mc.options.keyLeft, mc.options.keyRight,
                mc.options.keyJump, mc.options.keyShift, mc.options.keySprint};
    }

    // ── 最近用過（存在 config/berry_sp_building-recent.txt）─────────

    private static Path recentFile() {
        return FMLPaths.CONFIGDIR.get().resolve("berry_sp_building-recent.txt");
    }

    private static void loadRecent() {
        if (recentLoaded) return;
        recentLoaded = true;
        try {
            Path f = recentFile();
            if (Files.exists(f)) {
                for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    BlockState s = SpClipIO.parse(line.trim());
                    if (!s.isAir() && recent.size() < RECENT) recent.add(s);
                }
            }
        } catch (Exception ignored) {
            // 讀不到就用預設
        }
        if (recent.isEmpty()) {
            Block[] def = {Blocks.STONE, Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COBBLESTONE, Blocks.OAK_PLANKS,
                    Blocks.SAND, Blocks.STONE_BRICKS, Blocks.GLASS, Blocks.SHORT_GRASS};
            for (Block b : def) recent.add(b.defaultBlockState());
        }
        current = recent.get(0);
    }

    private static void saveRecent() {
        try {
            List<String> lines = new ArrayList<>();
            for (BlockState s : recent) lines.add(SpClipIO.stateString(s));
            Files.write(recentFile(), lines, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            // 存不了沒關係
        }
    }

    static void choose(BlockState s) {
        if (s == null || s.isAir()) return;
        current = s;
        recent.remove(s);
        recent.removeIf(r -> r.getBlock() == s.getBlock());
        recent.add(0, s);
        while (recent.size() > RECENT) recent.remove(recent.size() - 1);
    }

    // ── 方向性與建築模組自訂屬性（原版階梯 / 半磚 / 原木 + Yuushya 等通用支援）──

    private static final java.util.Set<String> CUSTOM_PROP_NAMES = java.util.Set.of(
            "form", "pos", "position", "shape", "variant", "style", "part", "type", "layer", "model");

    private static void syncRecentHead() {
        if (!recent.isEmpty() && recent.get(0).getBlock() == current.getBlock()) recent.set(0, current);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> Property<T> findPropByClass(BlockState s, Class<T> cls) {
        for (Property<?> p : s.getProperties()) {
            if (p.getValueClass() == cls) return (Property<T>) p;
        }
        return null;
    }

    private static Property<Direction> findFacingProp(BlockState s) {
        Property<Direction> fallback = null;
        for (Property<?> p : s.getProperties()) {
            if (p.getValueClass() == Direction.class) {
                @SuppressWarnings("unchecked") Property<Direction> dp = (Property<Direction>) p;
                if ("facing".equals(p.getName())) return dp;
                if (fallback == null) fallback = dp;
            }
        }
        return fallback;
    }

    private static Property<Direction.Axis> findAxisProp(BlockState s) {
        return findPropByClass(s, Direction.Axis.class);
    }

    private static List<Property<?>> findCustomProps(BlockState s) {
        List<Property<?>> out = new ArrayList<>(2);
        for (Property<?> p : s.getProperties()) {
            Class<?> cls = p.getValueClass();
            if (cls == Boolean.class || cls == Direction.class || cls == Direction.Axis.class
                    || cls == Half.class || cls == SlabType.class || cls == StairsShape.class || cls == AttachFace.class) continue;
            if (p == BlockStateProperties.ROTATION_16) continue;
            if (p.getPossibleValues().size() < 2) continue;
            if (CUSTOM_PROP_NAMES.contains(p.getName())) {
                out.add(p);
                if (out.size() >= 2) break;
            }
        }
        return out;
    }

    private static <T extends Comparable<T>> BlockState cycleProp(BlockState s, Property<T> p) {
        List<T> vals = new ArrayList<>(p.getPossibleValues());
        if (vals.size() < 2) return s;
        int idx = vals.indexOf(s.getValue(p));
        return s.setValue(p, vals.get((idx + 1) % vals.size()));
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String propValName(BlockState s, Property<T> p) {
        return p.getName(s.getValue(p));
    }

    private static boolean hasAutoFacing(BlockState s) {
        return findFacingProp(s) != null;
    }

    private static boolean canRotate(BlockState s) {
        return findFacingProp(s) != null
                || findAxisProp(s) != null
                || s.hasProperty(BlockStateProperties.ROTATION_16)
                || s.rotate(Rotation.CLOCKWISE_90) != s;
    }

    private static boolean canFlipVertical(BlockState s) {
        if (findPropByClass(s, Half.class) != null || findPropByClass(s, SlabType.class) != null
                || findPropByClass(s, AttachFace.class) != null) return true;
        Property<Direction> fp = findFacingProp(s);
        if (fp != null) {
            var vals = fp.getPossibleValues();
            return vals.contains(Direction.UP) || vals.contains(Direction.DOWN);
        }
        return false;
    }

    private static boolean hasStairsShape(BlockState s) {
        return findPropByClass(s, StairsShape.class) != null;
    }

    private static boolean hasBlockProps(BlockState s) {
        return canRotate(s) || canFlipVertical(s) || hasStairsShape(s) || !findCustomProps(s).isEmpty();
    }

    /** 實際放置 / 預覽用的方塊狀態（開啟「自動朝向」時依玩家視角自動套用朝向，相容任何模組 Direction 屬性） */
    private static BlockState effectiveCurrent() {
        BlockState s = current;
        if (!autoOrient) return s;
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) return s;
        Property<Direction> fp = findFacingProp(s);
        if (fp == null) return s;
        var vals = fp.getPossibleValues();
        Direction horiz = p.getDirection();
        boolean hasVert = vals.contains(Direction.UP) || vals.contains(Direction.DOWN);
        if (hasVert) {
            Direction want = p.getXRot() < -60f ? Direction.UP : p.getXRot() > 60f ? Direction.DOWN : horiz;
            if (vals.contains(want)) return s.setValue(fp, want);
        }
        return vals.contains(horiz) ? s.setValue(fp, horiz) : s;
    }

    /** 順時針旋轉目前方塊（即使模組未覆寫 rotate 也能直接轉 Direction / Axis 屬性） */
    private static void rotateCurrent() {
        BlockState s = effectiveCurrent();
        if (!canRotate(s)) return;
        autoOrient = false;
        Property<Direction.Axis> ap = findAxisProp(s);
        Property<Direction> fp = findFacingProp(s);
        if (ap != null && fp == null) {
            current = cycleProp(s, ap);
        } else if (s.hasProperty(BlockStateProperties.ROTATION_16)) {
            current = s.setValue(BlockStateProperties.ROTATION_16, (s.getValue(BlockStateProperties.ROTATION_16) + 1) & 15);
        } else if (fp != null) {
            Direction cur = s.getValue(fp);
            var vals = fp.getPossibleValues();
            if (cur.getAxis() == Direction.Axis.Y) {
                Direction next = vals.contains(Direction.NORTH) ? Direction.NORTH : cur;
                current = s.setValue(fp, next);
            } else {
                BlockState rotState = s.rotate(Rotation.CLOCKWISE_90);
                if (rotState != s) {
                    current = rotState;
                } else {
                    Direction d = cur;
                    for (int i = 0; i < 4; i++) {
                        d = d.getClockWise();
                        if (vals.contains(d)) { current = s.setValue(fp, d); break; }
                    }
                }
            }
        } else {
            current = s.rotate(Rotation.CLOCKWISE_90);
        }
        syncRecentHead();
    }

    /** 切換上下倒置 / 半磚型態 / 附著面 / 六向方塊朝上朝下 / 原木軸向 */
    private static void flipCurrent() {
        BlockState s = effectiveCurrent();
        Property<Half> hp = findPropByClass(s, Half.class);
        Property<SlabType> sp = findPropByClass(s, SlabType.class);
        Property<AttachFace> afp = findPropByClass(s, AttachFace.class);
        Property<Direction> fp = findFacingProp(s);
        Property<Direction.Axis> ap = findAxisProp(s);
        if (hp != null) {
            current = cycleProp(s, hp);
        } else if (sp != null) {
            current = cycleProp(s, sp);
        } else if (afp != null) {
            current = cycleProp(s, afp);
        } else if (fp != null && (fp.getPossibleValues().contains(Direction.UP) || fp.getPossibleValues().contains(Direction.DOWN))) {
            autoOrient = false;
            Direction cur = s.getValue(fp);
            var vals = fp.getPossibleValues();
            Direction next = cur == Direction.UP ? (vals.contains(Direction.DOWN) ? Direction.DOWN : Direction.NORTH)
                    : cur == Direction.DOWN ? (vals.contains(Direction.NORTH) ? Direction.NORTH : cur)
                    : (vals.contains(Direction.UP) ? Direction.UP : vals.contains(Direction.DOWN) ? Direction.DOWN : cur);
            if (vals.contains(next)) current = s.setValue(fp, next);
        } else if (ap != null) {
            rotateCurrent();
            return;
        } else {
            return;
        }
        syncRecentHead();
    }

    /** 切換階梯形狀（直 / 內角 / 外角） */
    private static void cycleStairsShape() {
        BlockState s = effectiveCurrent();
        Property<StairsShape> p = findPropByClass(s, StairsShape.class);
        if (p == null) return;
        current = cycleProp(s, p);
        syncRecentHead();
    }

    private static void cycleCustomProp(Property<?> prop) {
        BlockState s = effectiveCurrent();
        if (!s.hasProperty(prop)) return;
        current = cyclePropWildcard(s, prop);
        syncRecentHead();
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> BlockState cyclePropWildcard(BlockState s, Property<?> p) {
        return cycleProp(s, (Property<T>) p);
    }

    private static String dirLabel(Direction d) {
        return switch (d) {
            case NORTH -> tr("orient.n");
            case EAST -> tr("orient.e");
            case SOUTH -> tr("orient.s");
            case WEST -> tr("orient.w");
            case UP -> tr("orient.up");
            case DOWN -> tr("orient.down");
        };
    }

    private static String rotateBtnLabel(BlockState s) {
        Property<Direction> fp = findFacingProp(s);
        if (fp != null) return tr("orient.facing", dirLabel(s.getValue(fp)));
        Property<Direction.Axis> ap = findAxisProp(s);
        if (ap != null) return tr("orient.axis", s.getValue(ap).getName().toUpperCase());
        if (s.hasProperty(BlockStateProperties.ROTATION_16)) {
            return tr("orient.rot16", s.getValue(BlockStateProperties.ROTATION_16));
        }
        return tr("orient.rotate");
    }

    private static String flipBtnLabel(BlockState s) {
        Property<Half> hp = findPropByClass(s, Half.class);
        if (hp != null) {
            return tr(s.getValue(hp) == Half.TOP ? "orient.half_top" : "orient.half_bottom");
        }
        Property<SlabType> sp = findPropByClass(s, SlabType.class);
        if (sp != null) {
            SlabType t = s.getValue(sp);
            return tr(t == SlabType.TOP ? "orient.slab_top" : t == SlabType.DOUBLE ? "orient.slab_double" : "orient.slab_bottom");
        }
        Property<AttachFace> afp = findPropByClass(s, AttachFace.class);
        if (afp != null) {
            AttachFace f = s.getValue(afp);
            return tr(f == AttachFace.CEILING ? "orient.face_ceiling" : f == AttachFace.FLOOR ? "orient.face_floor" : "orient.face_wall");
        }
        return tr("orient.flip_v");
    }

    private static String stairsShapeLabel(BlockState s) {
        Property<StairsShape> p = findPropByClass(s, StairsShape.class);
        if (p == null) return tr("orient.stairs_straight");
        return switch (s.getValue(p)) {
            case INNER_LEFT -> tr("orient.stairs_il");
            case INNER_RIGHT -> tr("orient.stairs_ir");
            case OUTER_LEFT -> tr("orient.stairs_ol");
            case OUTER_RIGHT -> tr("orient.stairs_or");
            default -> tr("orient.stairs_straight");
        };
    }

    // ── 送給 server ─────────────────────────────────────────────

    private static void send(SpEditAction a) {
        ClientPacketDistributor.sendToServer(a);
    }

    private static SpEditAction action(int op, BlockPos a, BlockPos b, int strokeId, long seed, boolean er, int sp) {
        return action(op, a, b, strokeId, seed, er, sp, shape, size, brushH());
    }

    private static SpEditAction action(int op, BlockPos a, BlockPos b, int strokeId, long seed, boolean er, int sp, int shp, int w, int h) {
        return new SpEditAction(op, strokeId, a.asLong(), b == null ? 0L : b.asLong(), Block.getId(effectiveCurrent()), shp, sp,
                w, h, density, er, seed, rot, mirror);
    }

    private void sendBrush(BlockPos p) {
        if (lastStrokePos != null) {
            // 拖太快時中間補幾下，線才不會斷
            double dist = Math.sqrt(lastStrokePos.distSqr(p));
            double stepLen = Math.max(1.0, size / 2.0);
            int n = Math.min(16, (int) (dist / stepLen));
            for (int i = 1; i < n; i++) {
                double t = i / (double) n;
                BlockPos mid = BlockPos.containing(Mth.lerp(t, lastStrokePos.getX(), p.getX()) + 0.5,
                        Mth.lerp(t, lastStrokePos.getY(), p.getY()) + 0.5, Mth.lerp(t, lastStrokePos.getZ(), p.getZ()) + 0.5);
                send(action(SpEditAction.BRUSH, mid, null, stroke, strokeSeed, erase, special));
            }
        }
        send(action(SpEditAction.BRUSH, p, null, stroke, strokeSeed, erase, special));
        lastStrokePos = p;
        lastStrokeAt = System.currentTimeMillis();
    }

    private static BlockPos selEnd() { return selB != null ? selB : selA; }

    private void fillSelection(boolean er) {
        if (selA == null) {
            SpEditorClient.toast(tr("msg.select_first"));
            return;
        }
        send(action(SpEditAction.BOX, selA, selEnd(), 0, ThreadLocalRandom.current().nextLong(), er, er ? SpShape.SOLID : special));
    }

    private void copySelection() {
        if (selA == null) {
            SpEditorClient.toast(tr("msg.select_first"));
            return;
        }
        BlockPos b = selEnd();
        send(action(SpEditAction.COPY, selA, b, 0, 0L, false, 0));
        Minecraft mc = Minecraft.getInstance();
        clip = mc.level != null && SpClip.volume(selA, b) <= CLIENT_CLIP_MAX ? SpClip.read(mc.level, selA, b) : null;
        rot = 0;
        mirror = 0;
    }

    /** 現在的工具是不是用三步驟框盒子（框選填滿、選取） */
    private static boolean boxTool() { return tool == T_SELECT || tool == T_FILL && fillMode == 0; }

    /** 三步驟的第 3 步確認：填滿 = 送出去，選取 = 變成選取範圍 */
    private void confirmBox() {
        if (boxA == null || boxB == null) return;
        BlockPos top = new BlockPos(boxB.getX(), boxTop, boxB.getZ());
        if (tool == T_SELECT) {
            selA = boxA;
            selB = top;
        } else {
            send(action(SpEditAction.BOX, boxA, top, 0, ThreadLocalRandom.current().nextLong(), erase, special));
        }
        boxA = null;
        boxB = null;
    }

    static void setTool(int t) {
        if (t == T_PASTE && tool != T_PASTE) pasteReturn = tool;
        tool = t;
        resetSteps();
    }

    /** 拿剪貼簿 / 存檔出來貼：切到貼上，滑鼠那裡出現預覽，左鍵貼、右鍵取消 */
    static void enterPaste() {
        setTool(T_PASTE);
    }

    private static void resetSteps() {
        boxA = null;
        boxB = null;
        shA = null;
        shB = null;
        shLive = null;
    }

    private static void toggleAir() {
        airOn = !airOn;
        SpEditorClient.toast(airOn ? tr("msg.air_on", airDist) : tr("msg.air_off"));
    }

    // ── 形狀放置 ───────────────────────────────────────────────

    /** 這個形狀要幾步：牆面、方形、平放的圓形 = 3 步（第 3 步調高度）；地板、直立的圓形、球體 = 2 步 */
    private static int shSteps() {
        return shForm == S_WALL || shForm == S_BOX || shForm == S_CIRC && shDir == 0 ? 3 : 2;
    }

    /** 滑鼠射線打到「通過 point、法線是 axis 軸」的平面；打不到 = null */
    private static Vec3 axisPlaneHit(double mx, double my, Vec3 point, int axis) {
        Vec3 dir = SpEditorClient.ray(mx, my);
        if (dir == null) return null;
        Vec3 from = SpEditorClient.cam;
        double d = axis == 0 ? dir.x : axis == 1 ? dir.y : dir.z;
        if (Math.abs(d) < 1e-4) return null;
        double gap = axis == 0 ? point.x - from.x : axis == 1 ? point.y - from.y : point.z - from.z;
        double t = gap / d;
        if (t <= 0 || t > RANGE) return null;
        return from.add(dir.scale(t));
    }

    /**
     * 第 2 步：滑鼠打「通過第 1 點的水平面」決定對角 / 半徑（從上往下看、斜看都打得到）。
     * 牆面：拉的方向自動對齊東西或南北（比較長的那邊），高度在第 3 步調。
     * 直立的圓形：改打「正對鏡頭的直立面」，圓面朝向你看的方向（X 或 Z 比較接近的那一軸）。
     */
    private void updateShape(int mx, int my, boolean overUi) {
        if (tool != T_SHAPE || shA == null || overUi) return;
        Vec3 c = Vec3.atCenterOf(shA);
        if (shB == null) {
            if (shForm == S_CIRC && shDir == 1) {
                LocalPlayer pl = Minecraft.getInstance().player;
                Vec3 h = planeHit(mx, my, c);
                if (h == null || pl == null) return;
                Vec3 n = Vec3.directionFromRotation(0f, pl.getYRot());
                shLiveAxis = Math.abs(n.x) > Math.abs(n.z) ? 0 : 2;
                double du = shLiveAxis == 0 ? h.z - c.z : h.x - c.x, dv = h.y - c.y;
                shLiveR = Math.clamp((int) Math.round(Math.sqrt(du * du + dv * dv)), 0, MAX_R);
                shLive = shA;
                return;
            }
            Vec3 h = axisPlaneHit(mx, my, c, 1);
            if (h == null) return;
            int x = Math.clamp(Mth.floor(h.x), shA.getX() - 256, shA.getX() + 256);
            int z = Math.clamp(Mth.floor(h.z), shA.getZ() - 256, shA.getZ() + 256);
            if (shForm == S_WALL) {
                if (Math.abs(x - shA.getX()) >= Math.abs(z - shA.getZ())) z = shA.getZ();
                else x = shA.getX();
            }
            shLive = new BlockPos(x, shA.getY(), z);
            double dx = h.x - c.x, dz = h.z - c.z;
            shLiveR = Math.clamp((int) Math.round(Math.sqrt(dx * dx + dz * dz)), 0, MAX_R);
        } else if (!shManual) {
            Vec3 m = new Vec3((shA.getX() + shB.getX()) / 2.0 + 0.5, shA.getY() + 0.5, (shA.getZ() + shB.getZ()) / 2.0 + 0.5);
            Vec3 h = planeHit(mx, my, m);
            if (h != null) shTop = Math.clamp(Mth.floor(h.y), shA.getY() - 256, shA.getY() + 256);
        }
    }

    /** 第 2、3 步的點一下 */
    private void shapeClick() {
        if (shA == null) return;
        if (shB == null) {
            if (shLive == null) return;
            if (shSteps() == 3) {
                shB = shForm == S_CIRC ? shA : shLive;
                shR = shLiveR;
                shTop = shA.getY();
                shManual = false;
                return;
            }
            int r = shLiveR, x = shA.getX(), y = shA.getY(), z = shA.getZ();
            switch (shForm) {
                case S_FLOOR -> sendShape(SpShape.F_BOX, 1, shA, shLive, false);
                case S_CIRC -> {
                    if (shLiveAxis == 2) sendShape(SpShape.F_CYL, 2, new BlockPos(x - r, y - r, z), new BlockPos(x + r, y + r, z), shHollow);
                    else sendShape(SpShape.F_CYL, 0, new BlockPos(x, y - r, z - r), new BlockPos(x, y + r, z + r), shHollow);
                }
                default -> sendShape(SpShape.F_BALL, 1, shA.offset(-r, -r, -r), shA.offset(r, r, r), shHollow);
            }
        } else if (shForm == S_CIRC) {
            int r = shR;
            sendShape(SpShape.F_CYL, 1, new BlockPos(shA.getX() - r, shA.getY(), shA.getZ() - r),
                    new BlockPos(shA.getX() + r, shTop, shA.getZ() + r), shHollow);
        } else {
            sendShape(SpShape.F_BOX, 1, shA, new BlockPos(shB.getX(), shTop, shB.getZ()), shForm == S_BOX && shHollow);
        }
        shA = null;
        shB = null;
        shLive = null;
    }

    /** 「X × Y × Z 格」 */
    private static String boxSize(BlockPos a, BlockPos b) {
        return tr("ui.box_size", Math.abs(a.getX() - b.getX()) + 1, Math.abs(a.getY() - b.getY()) + 1, Math.abs(a.getZ() - b.getZ()) + 1);
    }

    private static void sendShape(int form, int axis, BlockPos a, BlockPos b, boolean hollow) {
        send(new SpEditAction(SpEditAction.SHAPE, 0, a.asLong(), b.asLong(), Block.getId(effectiveCurrent()), form, special,
                1, 1, density, erase, ThreadLocalRandom.current().nextLong(), hollow ? 1 : 0, axis));
    }

    /**
     * 滑鼠射線打到「通過 point、正對鏡頭（只看水平方向）的直立平面」的位置。
     * 用來從滑鼠上下算高度：填滿第 3 步、柱子往上拉。打不到 = null。
     */
    private static Vec3 planeHit(double mx, double my, Vec3 point) {
        Minecraft mc = Minecraft.getInstance();
        Vec3 dir = SpEditorClient.ray(mx, my);
        if (dir == null || mc.player == null) return null;
        Vec3 n = Vec3.directionFromRotation(0f, mc.player.getYRot());
        double denom = dir.x * n.x + dir.z * n.z;
        if (Math.abs(denom) < 1e-4) return null;
        Vec3 from = SpEditorClient.cam;
        double t = ((point.x - from.x) * n.x + (point.z - from.z) * n.z) / denom;
        if (t <= 0 || t > RANGE) return null;
        return from.add(dir.scale(t));
    }

    private void updateFillHeight(int mx, int my, boolean overUi) {
        if (!boxTool() || boxA == null || boxB == null || boxManual || overUi) return;
        Vec3 c = new Vec3((boxA.getX() + boxB.getX()) / 2.0 + 0.5, boxA.getY() + 0.5, (boxA.getZ() + boxB.getZ()) / 2.0 + 0.5);
        Vec3 h = planeHit(mx, my, c);
        if (h != null) boxTop = Math.clamp(Mth.floor(h.y), boxA.getY() - 256, boxA.getY() + 256);
    }

    private void startPillar(BlockPos base) {
        leftDown = true;
        stroke = strokeCounter++;
        strokeSeed = ThreadLocalRandom.current().nextLong();
        pillarBase = base;
        pillarTop = base.getY();
        sendLayer(base);
    }

    private void sendLayer(BlockPos p) {
        send(action(SpEditAction.BRUSH, p, null, stroke, strokeSeed, erase, SpShape.SOLID,
                pillarRound ? SpShape.CYLINDER : SpShape.CUBE, size, 1));
    }

    /** 按住往上拉：滑鼠比現在的頂高幾層就補幾層；水平位置鎖住（手抖也不會歪），放開才結束 */
    private void continuePillar(int mx, int my) {
        if (!leftDown || tool != T_PILLAR || pillarBase == null) return;
        Vec3 h = planeHit(mx, my, Vec3.atCenterOf(pillarBase));
        if (h == null) return;
        int want = Math.min(Mth.floor(h.y), pillarBase.getY() + 255);
        if (want <= pillarTop) return;
        int n = Math.min(want - pillarTop, 32);
        for (int i = 1; i <= n; i++) sendLayer(new BlockPos(pillarBase.getX(), pillarTop + i, pillarBase.getZ()));
        pillarTop += n;
    }

    private static void undo() { send(SpEditAction.simple(SpEditAction.UNDO)); }

    private static void redo() { send(SpEditAction.simple(SpEditAction.REDO)); }

    private void pick() {
        Minecraft mc = Minecraft.getInstance();
        if (hover == null || mc.level == null) return;
        BlockState s = mc.level.getBlockState(hover.getBlockPos());
        if (s.isAir()) return;
        if (hasAutoFacing(s)) autoOrient = false;
        choose(s);
        SpEditorClient.toast(tr("msg.picked", s.getBlock().getName().getString()));
    }

    // ── 滑鼠指到哪一格 ─────────────────────────────────────────

    private void updateHover(int mx, int my, boolean overUi) {
        hover = null;
        target = null;
        hoverAir = false;
        Minecraft mc = Minecraft.getInstance();
        if (overUi || mc.level == null || drawerT > 0.98f && mx >= width - drawerWidth() - 8) return;
        Vec3 dir = SpEditorClient.ray(mx, my);
        if (dir == null) return;
        Vec3 from = SpEditorClient.cam;
        BlockHitResult h = mc.level.clip(new ClipContext(from, from.add(dir.scale(RANGE)),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty()));
        if (h.getType() == HitResult.Type.MISS) {
            if (!airOn) return;
            // 憑空放：沒指到方塊 → 放置點在玩家前面 airDist 格（鏡頭拉遠時從玩家那裡算）
            Vec3 at = from.add(dir.scale(camDistNow + airDist));
            BlockPos ap = BlockPos.containing(at);
            if (mc.level.isOutsideBuildHeight(ap)) return;
            hover = new BlockHitResult(at, Direction.UP, ap, false);
            hoverAir = true;
            target = ap;
            return;
        }
        hover = h;
        BlockPos hp = h.getBlockPos();
        boolean outward = switch (tool) {
            case T_BRUSH -> !erase && (special == SpShape.SOLID || special == SpShape.COVER);
            case T_PILLAR, T_SHAPE -> !erase;
            case T_PASTE -> true;
            default -> false;
        };
        target = outward ? hp.relative(h.getDirection()) : hp;
    }

    private void continueStroke() {
        if (!leftDown || tool != T_BRUSH || target == null) return;
        if (target.equals(lastStrokePos) || System.currentTimeMillis() - lastStrokeAt < 35) return;
        sendBrush(target);
    }

    // ── 畫面 ────────────────────────────────────────────────────

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mx = g.mouseX(), my = g.mouseY();
        long now = System.nanoTime();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1e9f);
        lastFrame = now;
        drawerT = SpUi.approach(drawerT, drawerOpen ? 1f : 0f, 16f, dt);
        helpT = SpUi.approach(helpT, help ? 1f : 0f, 18f, dt);
        panelH = SpUi.approach(panelH, panelHTarget, 20f, dt);
        camDistNow = SpUi.approach(camDistNow, overview ? camDist : 0f, 10f, dt);

        boolean overUi = false;
        for (Hit h : lastHits) if (h.in(mx, my)) { overUi = true; break; }
        updateHover(mx, my, overUi);
        continueStroke();
        updateFillHeight(mx, my, overUi);
        updateShape(mx, my, overUi);
        continuePillar(mx, my);

        hits.clear();
        tip = null;
        drawTopBar(g, mx, my);
        drawToolPanel(g, mx, my);
        drawBlockBar(g, mx, my);
        drops.clear();
        rowGeo.clear();
        if (drawerT < 0.5f) drawLibrary(g, mx, my);
        if (drawerT > 0.01f) drawDrawer(g, mx, my);
        else gridVisible = false;
        drawStatusBar(g, mx, my);
        drawToast(g);
        if (helpT > 0.01f) drawHelp(g, mx, my);
        if (libDragging && libPress != null) {
            String nm = (libPress.dir() ? tr("lib.folder_prefix") : "") + libPress.name();
            float w = font.width(nm) + 14;
            SpUi.card(g, mx + 8, my + 4, w, 14, 7, SpUi.ACC, SpUi.ACC);
            SpUi.text(g, font, nm, mx + 15, my + 7, SpUi.WHITE);
        } else if (tip != null && helpT < 0.5f) g.setTooltipForNextFrame(font, tip, Optional.empty(), mx, my);
        lastHits = new ArrayList<>(hits);
        lastDrops = new ArrayList<>(drops);
        lastRowGeo = new ArrayList<>(rowGeo);
    }

    private void hit(float x, float y, float w, float h, Runnable act) {
        hits.add(new Hit(x, y, w, h, act));
    }

    private static boolean in(int mx, int my, float x, float y, float w, float h) {
        return mx >= x && my >= y && mx < x + w && my < y + h;
    }

    // 上排

    private void drawTopBar(GuiGraphicsExtractor g, int mx, int my) {
        float y = 6, h = 20;
        String[] toolLabels = trAll(TOOL_NAME_KEYS);
        String ov = tr("top.overview"), lb = tr("top.library"), ab = tr("top.air"), doneLab = tr("top.done");
        String[] ur = {tr("top.undo"), tr("top.redo")};
        String[] mode = {tr("top.draw"), tr("top.erase")};
        float toolW = segmentedWidth(toolLabels);
        float ow = font.width(ov) + 18, lw = font.width(lb) + 18, aw = font.width(ab) + 18;
        float dw = font.width(doneLab) + 22, urW = segmentedWidth(ur), mw = segmentedWidth(mode);
        float singleTotal = 6 + toolW + 6 + ow + 6 + lw + 6 + aw + 8 + mw + 6 + urW + 6 + h + 6 + dw + 6;
        boolean twoRows = singleTotal > width;
        topY = twoRows ? 56f : 32f;

        // 工具（第一排靠左）
        float x = segmented(g, mx, my, 6, y, toolLabels, tool, SpUi.ACC, i -> {
            setTool(i);
            leftDown = false;
            pillarBase = null;
        }, TOOL_KEYS);

        // 俯瞰 / 存檔 / 憑空（寬螢幕放第一排，窄螢幕自動折到第二排靠左）
        float ty = twoRows ? y + h + 4 : y;
        float ox = twoRows ? 6 : x + 6;
        boolean ohv = in(mx, my, ox, ty, ow, h);
        SpUi.card(g, ox, ty, ow, h, h / 2f, overview ? SpUi.ACC : ohv ? SpUi.S3 : SpUi.S1, overview ? SpUi.ACC : SpUi.LINE);
        SpUi.text(g, font, ov, ox + 9, ty + 6, overview ? SpUi.WHITE : SpUi.FG2);
        hit(ox, ty, ow, h, () -> setOverview(!overview));
        if (ohv) tip = List.of(Component.literal(tr("top.overview.tip")), Component.literal(tr(overview ? "top.overview.on" : "top.overview.off")));

        // 存檔欄（開 / 關）：跟分類側欄同一邊，開一個就關另一個
        float lx = ox + ow + 6;
        boolean lon = libOpen && !drawerOpen;
        boolean lhv = in(mx, my, lx, ty, lw, h);
        SpUi.card(g, lx, ty, lw, h, h / 2f, lon ? SpUi.ACC : lhv ? SpUi.S3 : SpUi.S1, lon ? SpUi.ACC : SpUi.LINE);
        SpUi.text(g, font, lb, lx + 9, ty + 6, lon ? SpUi.WHITE : SpUi.FG2);
        hit(lx, ty, lw, h, () -> {
            if (lon) libOpen = false;
            else {
                libOpen = true;
                drawerOpen = false;
            }
        });
        if (lhv) tip = List.of(Component.literal(tr("top.library.tip")), Component.literal(tr("top.library.desc")));

        // 憑空放（開 / 關）
        float ax = lx + lw + 6;
        boolean ahv = in(mx, my, ax, ty, aw, h);
        SpUi.card(g, ax, ty, aw, h, h / 2f, airOn ? SpUi.ACC : ahv ? SpUi.S3 : SpUi.S1, airOn ? SpUi.ACC : SpUi.LINE);
        SpUi.text(g, font, ab, ax + 9, ty + 6, airOn ? SpUi.WHITE : SpUi.FG2);
        hit(ax, ty, aw, h, SpEditorScreen::toggleAir);
        if (ahv) tip = List.of(Component.literal(tr("top.air.tip")), Component.literal(airOn
                ? tr("top.air.on", airDist) : tr("top.air.off")));

        // 第一排右邊：完成、?
        float rx = width - 6;
        rx -= dw;
        boolean hv = in(mx, my, rx, y, dw, h);
        SpUi.pill(g, font, doneLab, rx, y, dw, h, hv ? SpUi.mix(SpUi.ACC, SpUi.WHITE, 0.15f) : SpUi.ACC, SpUi.WHITE);
        hit(rx, y, dw, h, this::onClose);
        if (hv) tip = List.of(Component.literal(tr("top.done.tip")));

        rx -= h + 6;
        hv = in(mx, my, rx, y, h, h);
        SpUi.card(g, rx, y, h, h, h / 2f, hv ? SpUi.S3 : SpUi.S1, SpUi.LINE);
        SpUi.text(g, font, "?", rx + (h - font.width("?")) / 2f, y + 6, SpUi.FG);
        float hx = rx;
        hit(hx, y, h, h, () -> help = !help);

        // 復原重做、畫 / 擦（寬螢幕接在第一排左邊，窄螢幕折到第二排靠右）
        float r2x = twoRows ? width - 6 : rx - 6;
        r2x -= urW;
        float ux = r2x + 2;
        SpUi.card(g, r2x, ty, urW, h, h / 2f, SpUi.S1, SpUi.LINE);
        for (int i = 0; i < 2; i++) {
            float cw = font.width(ur[i]) + 14;
            boolean can = i == 0 ? SpEditorClient.undo > 0 : SpEditorClient.redo > 0;
            boolean chv = in(mx, my, ux, ty + 2, cw, h - 4);
            if (chv && can) SpUi.round(g, ux, ty + 2, cw, h - 4, (h - 4) / 2f, SpUi.S3);
            SpUi.text(g, font, ur[i], ux + 7, ty + 6, can ? SpUi.FG : SpUi.DIM);
            int which = i;
            hit(ux, ty + 2, cw, h - 4, () -> { if (which == 0) undo(); else redo(); });
            if (chv) tip = List.of(Component.literal(tr(i == 0 ? "top.undo.tip" : "top.redo.tip")),
                    Component.literal(i == 0 ? tr("top.undo.count", SpEditorClient.undo) : tr("top.redo.count", SpEditorClient.redo)));
            ux += cw + 2;
        }

        r2x -= mw + 6;
        segmented(g, mx, my, r2x, ty, mode, erase ? 1 : 0, erase ? SpUi.RED : SpUi.ACC, i -> erase = i == 1, new String[]{"E", "E"});
    }

    private float segmentedWidth(String[] labels) {
        float w = 4;
        for (String s : labels) w += font.width(s) + 14 + 2;
        return w - 2;
    }

    /** 一組膠囊（像對話編輯器的 繁 / 簡 / 英）；回傳右邊的 x */
    private float segmented(GuiGraphicsExtractor g, int mx, int my, float x, float y, String[] labels, int active, int accent,
                            java.util.function.IntConsumer on, String[] keys) {
        float h = 20, w = segmentedWidth(labels);
        SpUi.card(g, x, y, w, h, h / 2f, SpUi.S1, SpUi.LINE);
        float cx = x + 2;
        for (int i = 0; i < labels.length; i++) {
            float cw = font.width(labels[i]) + 14;
            boolean hv = in(mx, my, cx, y + 2, cw, h - 4);
            if (i == active) SpUi.round(g, cx, y + 2, cw, h - 4, (h - 4) / 2f, accent);
            else if (hv) SpUi.round(g, cx, y + 2, cw, h - 4, (h - 4) / 2f, SpUi.S3);
            SpUi.text(g, font, labels[i], cx + 7, y + 6, i == active ? SpUi.WHITE : SpUi.FG2);
            int which = i;
            hit(cx, y + 2, cw, h - 4, () -> on.accept(which));
            if (hv && keys != null) tip = List.of(Component.literal(tr("ui.key_tip", labels[i], keys[i])));
            cx += cw + 2;
        }
        return x + w;
    }

    // 左邊：工具設定

    private void drawToolPanel(GuiGraphicsExtractor g, int mx, int my) {
        float x = 6, y = topY, w = 132;
        float maxH = height - y - 18 - 44;
        float h = Math.min(panelH, maxH);
        SpUi.card(g, x, y, w, h, 10, SpUi.BG, SpUi.LINE);
        hit(x, y, w, h, null);
        g.enableScissor((int) x, (int) y, (int) (x + w), (int) (y + h));
        float cy = y + 9;
        SpUi.text(g, font, tr(TOOL_NAME_KEYS[tool]), x + 10, cy, SpUi.FG);
        String key = String.valueOf(tool + 1);
        SpUi.text(g, font, key, x + w - 10 - font.width(key), cy, SpUi.DIM);
        cy += 14;
        g.fill((int) x + 8, (int) cy, (int) (x + w - 8), (int) cy + 1, SpUi.LINE);
        cy += 7;
        float ix = x + 8, iw = w - 16;
        String blockUnit = tr("ui.unit_blocks");
        switch (tool) {
            case T_BRUSH -> {
                cy = label(g, tr("panel.shape"), ix, cy);
                cy = chips(g, mx, my, ix, cy, iw, trAll(SHAPE_NAME_KEYS), shape, 3, SpUi.ACC, i -> shape = i);
                cy += 6;
                cy = label(g, tr("panel.special"), ix, cy);
                cy = chips(g, mx, my, ix, cy, iw, trAll(SPECIAL_NAME_KEYS), special, 2, erase ? SpUi.RED : SpUi.ACC, i -> special = i);
                cy += 3;
                cy = para(g, tr(erase ? "panel.prefix_erase" : "panel.prefix_draw", tr(SPECIAL_HINT_KEYS[special][erase ? 1 : 0])), ix, cy, iw, SpUi.DIM);
                cy += 6;
                cy = slider(g, mx, my, ix, cy, iw, 1, tr("panel.width"), size, 1, MAX_WIDTH, blockUnit);
                cy += 4;
                cy = slider(g, mx, my, ix, cy, iw, 3, tr("panel.height"), brushH(), 1, MAX_WIDTH, blockUnit);
                cy += 3;
                cy = chips(g, mx, my, ix, cy, iw, new String[]{tr("panel.link_wh"), tr("panel.split_wh")}, linkH ? 0 : 1, 2, SpUi.ACC, i -> {
                    sizeY = size;
                    linkH = i == 0;
                });
                cy += 6;
                cy = slider(g, mx, my, ix, cy, iw, 2, tr("panel.density"), density, 1, 100, "%");
            }
            case T_PILLAR -> {
                cy = label(g, tr("panel.shape"), ix, cy);
                cy = chips(g, mx, my, ix, cy, iw, new String[]{tr("shape.cube"), tr("form.circle")}, pillarRound ? 1 : 0, 2, SpUi.ACC, i -> pillarRound = i == 1);
                cy += 6;
                cy = slider(g, mx, my, ix, cy, iw, 1, tr("panel.thickness"), size, 1, MAX_WIDTH, blockUnit);
                cy += 4;
                cy = slider(g, mx, my, ix, cy, iw, 2, tr("panel.density"), density, 1, 100, "%");
                cy += 6;
                cy = para(g, tr(erase ? "panel.pillar_erase_hint" : "panel.pillar_draw_hint"), ix, cy, iw, SpUi.FG2);
                if (pillarBase != null) {
                    cy += 3;
                    cy = para(g, tr("panel.pillar_layers", pillarTop - pillarBase.getY() + 1), ix, cy, iw, erase ? SpUi.RED : SpUi.ACC);
                }
            }
            case T_FILL -> {
                cy = label(g, tr("panel.mode"), ix, cy);
                cy = chips(g, mx, my, ix, cy, iw, new String[]{tr("fill.box"), tr("fill.flood")}, fillMode, 2, SpUi.ACC, i -> { fillMode = i; resetSteps(); });
                cy += 3;
                if (fillMode == 0) {
                    String step = boxA == null ? tr("step.box_1")
                            : boxB == null ? tr("step.box_2")
                            : tr("step.box_3");
                    cy = para(g, step, ix, cy, iw, SpUi.FG2);
                    if (boxB != null) {
                        int hh = Math.abs(boxTop - boxA.getY()) + 1;
                        cy = para(g, tr(boxTop < boxA.getY() ? "panel.height_down" : "panel.height_val", hh), ix, cy, iw, erase ? SpUi.RED : SpUi.ACC);
                    }
                    if (boxA != null) cy = para(g, tr("step.esc_back"), ix, cy, iw, SpUi.DIM);
                } else {
                    cy = para(g, tr("panel.flood_max", tr(FLOOD_HINT_KEYS[special][erase ? 1 : 0])), ix, cy, iw, SpUi.DIM);
                }
                cy += 6;
                cy = label(g, tr("panel.special"), ix, cy);
                cy = chips(g, mx, my, ix, cy, iw, trAll(SPECIAL_NAME_KEYS), special, 2, erase ? SpUi.RED : SpUi.ACC, i -> special = i);
                cy += 3;
                if (fillMode == 0) {
                    cy = para(g, tr(erase ? "panel.prefix_erase" : "panel.prefix_draw", tr(SPECIAL_HINT_KEYS[special][erase ? 1 : 0])), ix, cy, iw, SpUi.DIM);
                }
                cy += 6;
                cy = slider(g, mx, my, ix, cy, iw, 2, tr("panel.density"), density, 1, 100, "%");
            }
            case T_SHAPE -> {
                cy = label(g, tr("panel.shape"), ix, cy);
                cy = chips(g, mx, my, ix, cy, iw, trAll(FORM_NAME_KEYS), shForm, 3, SpUi.ACC, i -> { shForm = i; resetSteps(); });
                if (shForm == S_CIRC) {
                    cy += 6;
                    cy = chips(g, mx, my, ix, cy, iw, trAll(DIR_NAME_KEYS), shDir, 2, SpUi.ACC, i -> { shDir = i; resetSteps(); });
                }
                if (shForm >= S_BOX) {
                    cy += 6;
                    cy = chips(g, mx, my, ix, cy, iw, new String[]{tr("special.solid"), tr("shape.hollow")}, shHollow ? 1 : 0, 2, SpUi.ACC, i -> shHollow = i == 1);
                }
                cy += 6;
                int steps = shSteps();
                boolean round = shForm >= S_CIRC;
                String first = tr(round ? "step.shape_1_center" : shForm == S_WALL ? "step.shape_1_wall" : "step.shape_1_corner");
                String second = tr(round ? (shForm == S_CIRC && shDir == 1 ? "step.shape_2_circ_v"
                        : steps == 2 ? "step.shape_2_radius_place" : "step.shape_2_radius")
                        : shForm == S_WALL ? "step.shape_2_wall"
                        : shForm == S_FLOOR ? "step.shape_2_floor" : "step.shape_2_box");
                String step = shA == null ? tr("step.fmt", 1, steps, first)
                        : shB == null ? tr("step.fmt", 2, steps, second)
                        : tr("step.shape_3");
                cy = para(g, step, ix, cy, iw, SpUi.FG2);
                int col = erase ? SpUi.RED : SpUi.ACC;
                if (shA != null && shB == null && shLive != null) {
                    if (round) cy = para(g, tr("panel.radius_val", shLiveR, shLiveR * 2 + 1), ix, cy, iw, col);
                    else cy = para(g, boxSize(shA, shLive), ix, cy, iw, col);
                } else if (shB != null) {
                    int hh = Math.abs(shTop - shA.getY()) + 1;
                    cy = para(g, tr(shTop < shA.getY() ? "panel.height_down" : "panel.height_val", hh), ix, cy, iw, col);
                }
                if (shA != null) cy = para(g, tr("step.shape_cancel"), ix, cy, iw, SpUi.DIM);
                cy += 6;
                cy = label(g, tr("panel.special"), ix, cy);
                cy = chips(g, mx, my, ix, cy, iw, trAll(SPECIAL_NAME_KEYS), special, 2, erase ? SpUi.RED : SpUi.ACC, i -> special = i);
                cy += 3;
                cy = para(g, tr(erase ? "panel.prefix_erase" : "panel.prefix_draw", tr(SPECIAL_HINT_KEYS[special][erase ? 1 : 0])), ix, cy, iw, SpUi.DIM);
                cy += 6;
                cy = slider(g, mx, my, ix, cy, iw, 2, tr("panel.density"), density, 1, 100, "%");
            }
            case T_SELECT -> {
                String step = boxA == null ? tr("step.box_1")
                        : boxB == null ? tr("step.box_2")
                        : tr("step.box_3");
                cy = para(g, step, ix, cy, iw, SpUi.FG2);
                if (boxB != null) {
                    int hh = Math.abs(boxTop - boxA.getY()) + 1;
                    cy = para(g, tr(boxTop < boxA.getY() ? "panel.height_down" : "panel.height_val", hh), ix, cy, iw, SpUi.YEL);
                }
                String sub = boxA != null ? tr("step.rc_restart") : selA != null ? tr("step.rc_deselect") : "";
                if (!sub.isEmpty()) cy = para(g, sub, ix, cy, iw, SpUi.DIM);
                cy += 3;
                String info;
                if (selA == null) info = tr("panel.sel_none");
                else {
                    BlockPos b = selEnd();
                    info = tr("panel.sel_info", Math.abs(selA.getX() - b.getX()) + 1, Math.abs(selA.getY() - b.getY()) + 1,
                            Math.abs(selA.getZ() - b.getZ()) + 1);
                }
                cy = para(g, info, ix, cy, iw, SpUi.FG);
                cy += 6;
                cy = button(g, mx, my, ix, cy, iw, tr(erase ? "btn.erase_enter" : "btn.fill_enter"), selA != null, () -> fillSelection(erase));
                cy = button(g, mx, my, ix, cy, iw, tr("btn.clear_del"), selA != null, () -> fillSelection(true));
                cy = button(g, mx, my, ix, cy, iw, tr("btn.copy"), selA != null, this::copySelection);
                cy = button(g, mx, my, ix, cy, iw, tr("btn.save_lib"), selA != null, this::startSave);
                cy = button(g, mx, my, ix, cy, iw, tr("btn.deselect"), selA != null, () -> { selA = null; selB = null; });
            }
            case T_PASTE -> {
                boolean has = SpEditorClient.clipX > 0;
                SpTransform t = has ? new SpTransform(SpEditorClient.clipX, SpEditorClient.clipY, SpEditorClient.clipZ, rot, mirror) : null;
                cy = para(g, has ? tr("panel.clip_size", t.nx, t.sy, t.nz) : tr("panel.clip_empty"), ix, cy, iw, SpUi.FG);
                cy += 6;
                cy = button(g, mx, my, ix, cy, iw, tr("btn.rot_90"), has, () -> rot = (rot + 1) & 3);
                cy = button(g, mx, my, ix, cy, iw, tr("btn.flip_x"), has, () -> mirror ^= 1);
                cy = button(g, mx, my, ix, cy, iw, tr("btn.flip_z"), has, () -> mirror ^= 2);
                cy += 2;
                cy = chips(g, mx, my, ix, cy, iw, new String[]{tr("paste.skip_air"), tr("paste.with_air")}, pasteAir ? 1 : 0, 2, SpUi.ACC, i -> pasteAir = i == 1);
                cy += 3;
                cy = para(g, tr("panel.paste_hint") + (has && clip == null ? tr("panel.paste_outline_only") : ""), ix, cy, iw, SpUi.DIM);
            }
            default -> {
                cy = para(g, tr("panel.pick_hint_1"), ix, cy, iw, SpUi.FG2);
                cy += 3;
                cy = para(g, tr("panel.pick_hint_2"), ix, cy, iw, SpUi.DIM);
            }
        }
        g.disableScissor();
        panelHTarget = Math.min(maxH, cy - y + 10);
    }

    private float label(GuiGraphicsExtractor g, String s, float x, float y) {
        SpUi.text(g, font, s, x + 2, y, SpUi.FG2);
        return y + 12;
    }

    private float para(GuiGraphicsExtractor g, String s, float x, float y, float w, int col) {
        for (FormattedCharSequence line : font.split(Component.literal(s), (int) w - 4)) {
            g.pose().pushMatrix();
            g.pose().translate(x + 2 - (int) (x + 2), y - (int) y);
            g.text(font, line, (int) (x + 2), (int) y, col, false);
            g.pose().popMatrix();
            y += 10;
        }
        return y;
    }

    /** 一排一排的選項；回傳下面的 y */
    private float chips(GuiGraphicsExtractor g, int mx, int my, float x, float y, float w, String[] labels, int active, int cols, int accent,
                        java.util.function.IntConsumer on) {
        float gap = 3, ch = 16, cw = (w - gap * (cols - 1)) / cols;
        for (int i = 0; i < labels.length; i++) {
            float cx = x + (i % cols) * (cw + gap), cy = y + (i / cols) * (ch + gap);
            boolean hv = in(mx, my, cx, cy, cw, ch);
            int bg = i == active ? accent : hv ? SpUi.S3 : SpUi.S2;
            SpUi.pill(g, font, SpUi.fit(font, labels[i], (int) cw - 6), cx, cy, cw, ch, bg, i == active ? SpUi.WHITE : SpUi.FG);
            int which = i;
            hit(cx, cy, cw, ch, () -> on.accept(which));
        }
        int rows = (labels.length + cols - 1) / cols;
        return y + rows * (ch + gap) - gap;
    }

    private float button(GuiGraphicsExtractor g, int mx, int my, float x, float y, float w, String label, boolean enabled, Runnable act) {
        float h = 16;
        boolean hv = enabled && in(mx, my, x, y, w, h);
        SpUi.card(g, x, y, w, h, h / 2f, hv ? SpUi.S3 : SpUi.S2, SpUi.LINE);
        String fit = SpUi.fit(font, label, (int) w - 8);
        SpUi.text(g, font, fit, x + (w - font.width(fit)) / 2f, y + 4, enabled ? SpUi.FG : SpUi.DIM);
        if (enabled) hit(x, y, w, h, act);
        return y + h + 3;
    }

    /** 標題 + 數字 + 拉桿（兩邊 − +）；id 1 = 寬度、2 = 密度、3 = 高度 */
    private float slider(GuiGraphicsExtractor g, int mx, int my, float x, float y, float w, int id, String name, int value, int min, int max, String unit) {
        SpUi.text(g, font, name, x + 2, y, SpUi.FG2);
        String v = value + unit;
        SpUi.text(g, font, v, x + w - 2 - font.width(v), y, SpUi.FG);
        y += 12;
        float b = 12;
        boolean hm = in(mx, my, x, y, b, b), hp = in(mx, my, x + w - b, y, b, b);
        SpUi.round(g, x, y, b, b, b / 2f, hm ? SpUi.S3 : SpUi.S2);
        SpUi.text(g, font, "-", x + (b - font.width("-")) / 2f, y + 2, SpUi.FG);
        SpUi.round(g, x + w - b, y, b, b, b / 2f, hp ? SpUi.S3 : SpUi.S2);
        SpUi.text(g, font, "+", x + w - b + (b - font.width("+")) / 2f, y + 2, SpUi.FG);
        hit(x, y, b, b, () -> setSlider(id, value - 1));
        hit(x + w - b, y, b, b, () -> setSlider(id, value + 1));
        float tx = x + b + 5, tw = w - 2 * b - 10;
        float t = (value - min) / (float) (max - min);
        SpUi.round(g, tx, y + 4, tw, 4, 2, SpUi.S3);
        SpUi.round(g, tx, y + 4, Math.max(4, tw * t), 4, 2, erase && id != 2 ? SpUi.RED : SpUi.ACC);
        float kx = tx + tw * t;
        boolean hk = in(mx, my, tx - 2, y, tw + 4, b) || sliderDrag == id;
        SpUi.round(g, kx - (hk ? 5 : 4), y + (hk ? 1 : 2), hk ? 10 : 8, hk ? 10 : 8, 5, SpUi.WHITE);
        sliderGeo[id][0] = tx;
        sliderGeo[id][1] = tw;
        hit(tx - 2, y, tw + 4, b, () -> {
            sliderDrag = id;
            dragSlider(clickX);
        });
        return y + b;
    }

    private void dragSlider(double mx) {
        int id = sliderDrag;
        if (id <= 0) return;
        float tx = sliderGeo[id][0], tw = sliderGeo[id][1];
        float t = tw <= 0 ? 0 : (float) Math.clamp((mx - tx) / tw, 0.0, 1.0);
        int min = 1, max = id == 2 ? 100 : MAX_WIDTH;
        setSlider(id, Math.round(min + t * (max - min)));
    }

    /** id 1 = 寬度、2 = 密度、3 = 高度（一起調時改高度 = 改寬度） */
    private static void setSlider(int id, int v) {
        if (id == 1 || id == 3 && linkH) size = Math.clamp(v, 1, MAX_WIDTH);
        else if (id == 3) sizeY = Math.clamp(v, 1, MAX_WIDTH);
        else density = Math.clamp(v, 1, 100);
    }

    // 下面：方塊列

    private void drawBlockBar(GuiGraphicsExtractor g, int mx, int my) {
        float slot = 20, gap = 2, cur = 26;
        String cat = tr("bar.catalog");
        float catW = font.width(cat) + 18;
        float w = 8 + cur + 8 + RECENT * (slot + gap) - gap + 8 + catW + 6;
        float h = 32, x = (width - w) / 2f, y = height - 14 - h - 4;
        barRight = x + w;
        barTop = y - 15;
        SpUi.card(g, x, y, w, h, 12, SpUi.BG, SpUi.LINE);
        hit(x, y, w, h, null);

        // 現在的方塊方向 / 狀態調整列（只有方向性方塊如階梯、半磚、原木等才會出現）
        BlockState eff = effectiveCurrent();
        boolean showProps = !erase && hasBlockProps(eff);
        float nameY = y - 15;
        if (showProps) {
            float py = y - 16, ph = 14, pgap = 3;
            List<String> labs = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            List<Boolean> ons = new ArrayList<>();
            List<String> tips = new ArrayList<>();
            if (canRotate(eff)) {
                labs.add(rotateBtnLabel(eff));
                acts.add(SpEditorScreen::rotateCurrent);
                ons.add(false);
                tips.add(tr("orient.rotate.tip"));
            }
            if (canFlipVertical(eff)) {
                labs.add(flipBtnLabel(eff));
                acts.add(SpEditorScreen::flipCurrent);
                Property<Half> hp = findPropByClass(eff, Half.class);
                Property<SlabType> sp = findPropByClass(eff, SlabType.class);
                ons.add(hp != null && eff.getValue(hp) == Half.TOP || sp != null && eff.getValue(sp) != SlabType.BOTTOM);
                tips.add(tr("orient.flip.tip"));
            }
            if (hasStairsShape(eff)) {
                labs.add(stairsShapeLabel(eff));
                acts.add(SpEditorScreen::cycleStairsShape);
                Property<StairsShape> ssp = findPropByClass(eff, StairsShape.class);
                ons.add(ssp != null && eff.getValue(ssp) != StairsShape.STRAIGHT);
                tips.add(tr("orient.stairs.tip"));
            }
            for (Property<?> cp : findCustomProps(eff)) {
                @SuppressWarnings("unchecked")
                String val = propValName(eff, (Property) cp);
                labs.add(cp.getName() + ":" + val);
                acts.add(() -> cycleCustomProp(cp));
                ons.add(false);
                tips.add(tr("orient.custom.tip", cp.getName()));
            }
            if (hasAutoFacing(eff)) {
                labs.add(tr(autoOrient ? "orient.auto_on" : "orient.auto_off"));
                acts.add(() -> {
                    if (autoOrient) {
                        current = effectiveCurrent();
                        autoOrient = false;
                        syncRecentHead();
                    } else {
                        autoOrient = true;
                    }
                });
                ons.add(autoOrient);
                tips.add(tr("orient.auto.tip"));
            }
            float totalW = 0;
            float[] ws = new float[labs.size()];
            for (int i = 0; i < labs.size(); i++) {
                ws[i] = font.width(labs.get(i)) + 12;
                totalW += ws[i] + (i > 0 ? pgap : 0);
            }
            float px = (width - totalW) / 2f;
            for (int i = 0; i < labs.size(); i++) {
                boolean phv = in(mx, my, px, py, ws[i], ph);
                boolean on = ons.get(i);
                SpUi.card(g, px, py, ws[i], ph, ph / 2f, on ? SpUi.ACC : phv ? SpUi.S3 : SpUi.BG, on ? SpUi.ACC : SpUi.LINE);
                SpUi.text(g, font, labs.get(i), px + 6, py + 3, on ? SpUi.WHITE : SpUi.FG);
                hit(px, py, ws[i], ph, acts.get(i));
                if (phv) tip = List.of(Component.literal(tips.get(i)));
                px += ws[i] + pgap;
            }
            nameY = y - 31;
            barTop = nameY;
        }

        // 現在的方塊名字（在列的上面）
        String rawNm = current.getBlock().getName().getString();
        String nm = erase ? tr("bar.block_erase", rawNm) : rawNm;
        float nw = font.width(nm) + 14;
        SpUi.card(g, (width - nw) / 2f, nameY, nw, 13, 6.5f, SpUi.BG, SpUi.LINE);
        SpUi.text(g, font, nm, (width - font.width(nm)) / 2f, nameY + 3, erase ? SpUi.RED : SpUi.FG);

        float cx = x + 8, cy = y + 3;
        SpUi.card(g, cx, cy, cur, cur, 7, SpUi.S2, erase ? SpUi.RED : SpUi.ACC);
        icon(g, current, cx + 5, cy + 5);
        if (in(mx, my, cx, cy, cur, cur)) tip = blockTip(current);
        hit(cx, cy, cur, cur, () -> drawerOpen = !drawerOpen);

        float sx = cx + cur + 8, sy = y + 6;
        for (int i = 0; i < RECENT; i++) {
            float px = sx + i * (slot + gap);
            if (i >= recent.size()) {
                SpUi.round(g, px, sy, slot, slot, 5, SpUi.alpha(SpUi.S1, 0.5f));
                continue;
            }
            BlockState s = recent.get(i);
            boolean hv = in(mx, my, px, sy, slot, slot);
            boolean sel = s == current;
            if (sel) SpUi.card(g, px, sy, slot, slot, 5, SpUi.S2, SpUi.LINE2);
            else SpUi.round(g, px, sy, slot, slot, 5, hv ? SpUi.S3 : SpUi.S1);
            icon(g, s, px + 2, sy + 2);
            if (hv) tip = blockTip(s);
            hit(px, sy, slot, slot, () -> choose(s));
        }

        float bx = sx + RECENT * (slot + gap) - gap + 8, by = y + 6;
        boolean hv = in(mx, my, bx, by, catW, 20);
        SpUi.pill(g, font, cat, bx, by, catW, 20, drawerOpen ? SpUi.ACC : hv ? SpUi.S3 : SpUi.S2, drawerOpen ? SpUi.WHITE : SpUi.FG);
        hit(bx, by, catW, 20, () -> drawerOpen = !drawerOpen);
        if (hv) tip = List.of(Component.literal(tr("bar.catalog.tip")), Component.literal(tr("bar.catalog.search_tip")));
    }

    /** 方塊的圖示：有物品畫物品，沒有（水、火…）畫地圖顏色的小方塊 */
    private void icon(GuiGraphicsExtractor g, BlockState s, float x, float y) {
        ItemStack st = s.getBlock().asItem() == Items.AIR ? ItemStack.EMPTY : new ItemStack(s.getBlock());
        if (!st.isEmpty()) {
            g.item(st, (int) x, (int) y);
            return;
        }
        int col = 0xFF888888;
        try {
            col = 0xFF000000 | s.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).col;
        } catch (Exception ignored) {
            // 有些方塊沒辦法在空世界算顏色
        }
        SpUi.card(g, x + 1, y + 1, 14, 14, 3, col, SpUi.LINE2);
        String c = s.getBlock().getName().getString();
        String first = c.isEmpty() ? "?" : c.substring(0, c.offsetByCodePoints(0, 1));
        SpUi.text(g, font, first, x + 8 - font.width(first) / 2f, y + 4, SpUi.WHITE);
    }

    private static List<Component> blockTip(BlockState s) {
        return List.of(Component.literal(s.getBlock().getName().getString()),
                Component.literal(BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString()).withStyle(st -> st.withColor(0x7f7f88)));
    }

    // 右邊：分類側欄

    private float drawerWidth() {
        return Math.min(300, width - 160);
    }

    private void drawDrawer(GuiGraphicsExtractor g, int mx, int my) {
        g.nextStratum();
        SpBlockCatalog.ensure();
        float dw = drawerWidth();
        float e = SpUi.ease(drawerT);
        float x = width + 2 - (dw + 8) * e, y = topY, h = height - topY - 18;
        SpUi.card(g, x, y, dw, h, 12, SpUi.BG, SpUi.LINE);
        hit(x, y, dw, h, null);

        SpUi.text(g, font, tr("drawer.title"), x + 10, y + 9, SpUi.FG);
        float cb = 14, cbx = x + dw - 8 - cb, cby = y + 6;
        boolean hc = in(mx, my, cbx, cby, cb, cb);
        SpUi.round(g, cbx, cby, cb, cb, cb / 2f, hc ? SpUi.S3 : SpUi.alpha(SpUi.S2, 0f));
        SpUi.text(g, font, "×", cbx + (cb - font.width("×")) / 2f, cby + 3, SpUi.FG2);
        hit(cbx, cby, cb, cb, () -> drawerOpen = false);

        // 搜尋
        float sx = x + 8, sy = y + 24, sw = dw - 16, sh = 16;
        SpUi.card(g, sx, sy, sw, sh, 8, SpUi.S1, searchFocus ? SpUi.ACC : SpUi.LINE);
        if (search.isEmpty() && !searchFocus) SpUi.text(g, font, tr("drawer.search_placeholder"), sx + 8, sy + 4, SpUi.DIM);
        else {
            String shown = search;
            while (font.width(shown) > sw - 20 && !shown.isEmpty()) shown = shown.substring(1);
            SpUi.text(g, font, shown, sx + 8, sy + 4, SpUi.FG);
            if (searchFocus && (System.currentTimeMillis() / 500) % 2 == 0) {
                float cx = sx + 8 + font.width(shown) + 1;
                g.fill((int) cx, (int) sy + 3, (int) cx + 1, (int) (sy + sh - 3), SpUi.ACC);
            }
        }
        if (!search.isEmpty()) {
            float xx = sx + sw - 14;
            hit(xx, sy, 14, sh, () -> { search = ""; gridScroll = 0; });
            SpUi.text(g, font, "×", xx + 3, sy + 4, in(mx, my, xx, sy, 14, sh) ? SpUi.FG : SpUi.DIM);
        }
        hit(sx, sy, sw - (search.isEmpty() ? 0 : 14), sh, () -> searchFocus = true);

        float top = sy + sh + 8, bottom = y + h - 8;
        List<SpBlockCatalog.ModCat> mods = SpBlockCatalog.mods;
        if (mods.isEmpty()) {
            SpUi.text(g, font, tr("drawer.no_blocks"), x + 10, top, SpUi.DIM);
            return;
        }
        modSel = Math.clamp(modSel, 0, mods.size() - 1);

        // 左欄：模組
        float lw = 86, lx = x + 6;
        modX = lx;
        modY = top;
        modW = lw;
        modH = bottom - top;
        float rowH = 16;
        float maxModScroll = Math.max(0, mods.size() * (rowH + 2) - modH);
        modScroll = Math.clamp(modScroll, 0f, maxModScroll);
        g.enableScissor((int) lx, (int) top, (int) (lx + lw), (int) bottom);
        for (int i = 0; i < mods.size(); i++) {
            float ry = top + i * (rowH + 2) - modScroll;
            if (ry + rowH < top || ry > bottom) continue;
            SpBlockCatalog.ModCat m = mods.get(i);
            boolean act = i == modSel && search.isEmpty();
            boolean hv = in(mx, my, lx, ry, lw, rowH) && my >= top && my < bottom;
            if (act) SpUi.round(g, lx, ry, lw, rowH, 8, SpUi.ACCBG);
            else if (hv) SpUi.round(g, lx, ry, lw, rowH, 8, SpUi.S2);
            String cnt = String.valueOf(m.all.size());
            SpUi.text(g, font, SpUi.fit(font, m.name, (int) (lw - 16 - font.width(cnt))), lx + 7, ry + 4, act ? SpUi.ACC : SpUi.FG);
            SpUi.text(g, font, cnt, lx + lw - 6 - font.width(cnt), ry + 4, SpUi.DIM);
            int which = i;
            float vy = Math.max(ry, top), vh = Math.min(ry + rowH, bottom) - vy;
            if (vh > 0) hit(lx, vy, lw, vh, () -> {
                modSel = which;
                groupSel = 0;
                gridScroll = 0;
                tabScroll = 0;
                search = "";
            });
        }
        g.disableScissor();
        g.fill((int) (lx + lw + 3), (int) top, (int) (lx + lw + 4), (int) bottom, SpUi.LINE);

        // 右邊：分頁（有高度上限 + 獨立可滾動，避免像 Yuushya 這種超多分頁把方塊格擠爆）+ 方塊格子
        float cx = lx + lw + 8, cw = x + dw - 6 - cx;
        float cy = top;
        tabW = 0;
        tabH = 0;
        List<SpBlockCatalog.Entry> list;
        if (!search.isEmpty()) {
            list = SpBlockCatalog.search(search);
            SpUi.text(g, font, tr("drawer.search_results", list.size()), cx + 2, cy + 2, SpUi.FG2);
            cy += 14;
        } else {
            SpBlockCatalog.ModCat m = mods.get(modSel);
            groupSel = Math.clamp(groupSel, 0, m.groups.size());
            int nTabs = m.groups.size() + 1;
            String[] tLabs = new String[nTabs];
            float[] tX = new float[nTabs], tY = new float[nTabs], tW = new float[nTabs];
            float ch = 14, innerW = cw - 5, px = 0, py = 0;
            for (int i = 0; i < nTabs; i++) {
                String lab = i == 0 ? tr("drawer.all") : m.groups.get(i - 1).label;
                lab = SpUi.fit(font, lab, (int) innerW - 12);
                float pw = font.width(lab) + 12;
                if (px + pw > innerW && px > 0) {
                    px = 0;
                    py += ch + 3;
                }
                tLabs[i] = lab;
                tX[i] = px;
                tY[i] = py;
                tW[i] = pw;
                px += pw + 3;
            }
            float tabTotal = py + ch;
            float maxTabH = Math.max(31f, Math.min(54f, (bottom - top) * 0.36f));
            float viewTabH = Math.min(tabTotal, maxTabH);
            float maxTabScroll = Math.max(0f, tabTotal - viewTabH);
            tabScroll = Math.clamp(tabScroll, 0f, maxTabScroll);
            tabX = cx;
            tabY = top;
            tabW = cw;
            tabH = viewTabH;
            float tabBot = top + viewTabH;
            g.enableScissor((int) cx, (int) top, (int) (cx + cw), (int) tabBot);
            for (int i = 0; i < nTabs; i++) {
                float ry = top + tY[i] - tabScroll;
                if (ry + ch <= top || ry >= tabBot) continue;
                float rx = cx + tX[i], rw = tW[i];
                float vy = Math.max(ry, top), vh = Math.min(ry + ch, tabBot) - vy;
                boolean act = i == groupSel, hv = in(mx, my, rx, vy, rw, vh);
                SpUi.pill(g, font, tLabs[i], rx, ry, rw, ch, act ? SpUi.ACC : hv ? SpUi.S3 : SpUi.S2, act ? SpUi.WHITE : SpUi.FG2);
                int which = i;
                if (vh > 0) hit(rx, vy, rw, vh, () -> { groupSel = which; gridScroll = 0; });
            }
            g.disableScissor();
            if (maxTabScroll > 0) {
                float sth = Math.max(12f, viewTabH * viewTabH / tabTotal);
                float sty = top + (viewTabH - sth) * (tabScroll / maxTabScroll);
                SpUi.round(g, cx + cw - 2, sty, 2, sth, 1, SpUi.LINE2);
            }
            g.fill((int) cx, (int) (tabBot + 2), (int) (cx + cw), (int) (tabBot + 3), SpUi.LINE);
            cy = tabBot + 6;
            list = groupSel == 0 ? m.all : m.groups.get(groupSel - 1).list;
        }

        float cell = 20, gap = 2;
        int cols = Math.max(1, (int) ((cw + gap) / (cell + gap)));
        int rows = (list.size() + cols - 1) / cols;
        gridX = cx;
        gridY = cy;
        gridW = cw;
        gridH = Math.max(0f, bottom - cy);
        gridVisible = gridH > 4f;
        float maxScroll = Math.max(0, rows * (cell + gap) - gridH);
        gridScroll = Math.clamp(gridScroll, 0f, maxScroll);
        if (gridVisible) {
            g.enableScissor((int) cx, (int) cy, (int) (cx + cw), (int) bottom);
            int firstRow = Math.max(0, (int) (gridScroll / (cell + gap)));
            int lastRow = Math.min(rows - 1, (int) ((gridScroll + gridH) / (cell + gap)) + 1);
            for (int r = firstRow; r <= lastRow; r++) {
                for (int c = 0; c < cols; c++) {
                    int i = r * cols + c;
                    if (i >= list.size()) break;
                    SpBlockCatalog.Entry en = list.get(i);
                    float px = cx + c * (cell + gap), py = cy + r * (cell + gap) - gridScroll;
                    boolean hv = in(mx, my, px, py, cell, cell) && my >= cy && my < bottom;
                    boolean sel = en.block() == current.getBlock();
                    if (sel) SpUi.card(g, px, py, cell, cell, 5, SpUi.S2, SpUi.ACC);
                    else SpUi.round(g, px, py, cell, cell, 5, hv ? SpUi.S3 : SpUi.S1);
                    if (!en.icon().isEmpty()) g.item(en.icon(), (int) px + 2, (int) py + 2);
                    else icon(g, en.block().defaultBlockState(), px + 2, py + 2);
                    if (hv) tip = List.of(Component.literal(en.name()), Component.literal(en.id()).withStyle(st -> st.withColor(0x7f7f88)));
                    float vy = Math.max(py, cy), vh = Math.min(py + cell, bottom) - vy;
                    if (vh > 0) hit(px, vy, cell, vh, () -> choose(en.block().defaultBlockState()));
                }
            }
            g.disableScissor();
            if (list.isEmpty()) SpUi.text(g, font, tr("drawer.not_found"), cx + 2, cy + 4, SpUi.DIM);
            if (maxScroll > 0) {
                float th = Math.max(16, gridH * gridH / (rows * (cell + gap)));
                float ty = cy + (gridH - th) * (gridScroll / maxScroll);
                SpUi.round(g, x + dw - 4, ty, 2, th, 1, SpUi.LINE2);
            }
        }
    }

    // 右邊：存檔欄

    private float nameBX, nameBY, nameBW, nameBH;

    private void drawLibrary(GuiGraphicsExtractor g, int mx, int my) {
        float w = 140, x = width - 6 - w, y = topY;
        listW = 0;
        if (!libOpen) return;
        // 下面的方塊列擋到就停在它上面；畫面太矮就蓋過去（不要整個不見）
        float bottom = x < barRight ? barTop - 6 : height - 18;
        if (bottom - y < 110) bottom = height - 18;
        float h = bottom - y;
        SpUi.card(g, x, y, w, h, 10, SpUi.BG, SpUi.LINE);
        hit(x, y, w, h, null);

        float cy = y + 9;
        SpUi.text(g, font, tr("lib.title"), x + 10, cy, SpUi.FG);
        float cb = 14, cbx = x + w - 8 - cb, cby = y + 6;
        boolean hc = in(mx, my, cbx, cby, cb, cb);
        SpUi.round(g, cbx, cby, cb, cb, cb / 2f, hc ? SpUi.S3 : SpUi.alpha(SpUi.S2, 0f));
        SpUi.text(g, font, "▸", cbx + (cb - font.width("▸")) / 2f, cby + 3, SpUi.FG2);
        hit(cbx, cby, cb, cb, () -> libOpen = false);
        if (hc) tip = List.of(Component.literal(tr("lib.collapse_tip")));
        cy += 14;
        g.fill((int) x + 8, (int) cy, (int) (x + w - 8), (int) cy + 1, SpUi.LINE);
        cy += 6;
        float ix = x + 8, iw = w - 16, bw = (iw - 3) / 2f;
        button(g, mx, my, ix, cy, bw, tr("lib.save_sel"), selA != null, this::startSave);
        if (in(mx, my, ix, cy, bw, 16)) tip = List.of(Component.literal(tr("lib.save_sel.tip")),
                Component.literal(tr(selA == null ? "msg.select_first" : "lib.save_sel.cur_dir")));
        button(g, mx, my, ix + bw + 3, cy, bw, tr("lib.new_folder"), true, () -> startName(2, "", null, null));
        cy += 20;

        // 打名字
        if (nameMode != 0) {
            cy = label(g, tr(nameMode == 1 ? "lib.name_save" : nameMode == 2 ? "lib.name_folder" : "lib.name_rename"), ix, cy);
            nameBX = ix;
            nameBY = cy;
            nameBW = iw;
            nameBH = 16;
            SpUi.card(g, ix, cy, iw, 16, 8, SpUi.S1, SpUi.ACC);
            String shown = nameText;
            while (font.width(shown) > iw - 16 && !shown.isEmpty()) shown = shown.substring(1);
            if (shown.isEmpty()) SpUi.text(g, font, tr(nameMode == 2 ? "lib.default_folder" : "lib.untitled"), ix + 7, cy + 4, SpUi.DIM);
            else SpUi.text(g, font, shown, ix + 7, cy + 4, SpUi.FG);
            if ((System.currentTimeMillis() / 500) % 2 == 0) {
                float tx = ix + 7 + font.width(shown) + 1;
                g.fill((int) tx, (int) cy + 3, (int) tx + 1, (int) cy + 13, SpUi.ACC);
            }
            hit(ix, cy, iw, 16, null);
            cy += 19;
            cy = para(g, tr("lib.name_hint"), ix, cy, iw, SpUi.DIM);
            cy += 4;
        }

        // 上一層（也可以把東西拖上來）
        Path parent = SpLibrary.parent();
        if (parent != null) {
            boolean hv = in(mx, my, ix, cy, iw, 16);
            boolean dropHere = libDragging && hv;
            SpUi.card(g, ix, cy, iw, 16, 6, dropHere ? SpUi.ACCBG : hv ? SpUi.S3 : SpUi.S1, dropHere ? SpUi.ACC : SpUi.LINE);
            SpUi.text(g, font, SpUi.fit(font, tr("lib.parent_dir", SpLibrary.cwd), (int) iw - 12), ix + 6, cy + 4, SpUi.FG2);
            hit(ix, cy, iw, 16, () -> { SpLibrary.up(); libScroll = 0; });
            drops.add(new Drop(ix, cy, iw, 16, parent, false));
            cy += 19;
        }

        // 剪貼簿：點一下拿出來貼
        if (SpEditorClient.clipX > 0) {
            boolean hv = in(mx, my, ix, cy, iw, 18);
            boolean on = tool == T_PASTE;
            SpUi.card(g, ix, cy, iw, 18, 6, on ? SpUi.ACCBG : hv ? SpUi.S3 : SpUi.S1, on ? SpUi.ACC : SpUi.LINE);
            SpUi.text(g, font, tr("lib.clipboard"), ix + 6, cy + 5, SpUi.FG);
            String dm = SpEditorClient.clipX + "×" + SpEditorClient.clipY + "×" + SpEditorClient.clipZ;
            SpUi.text(g, font, dm, ix + iw - 6 - font.width(dm), cy + 5, SpUi.DIM);
            hit(ix, cy, iw, 18, SpEditorScreen::enterPaste);
            if (hv) tip = List.of(Component.literal(tr("lib.clipboard.tip")), Component.literal(tr("lib.clipboard.desc")));
            cy += 22;
        }

        // 垃圾桶（最下面）
        float th = 20, ty = bottom - 6 - th;
        boolean overTrash = libDragging && in(mx, my, ix, ty, iw, th);
        SpUi.card(g, ix, ty, iw, th, 8, overTrash ? SpUi.RED : libDragging ? SpUi.REDBG : SpUi.S1, libDragging ? SpUi.RED : SpUi.LINE);
        String tt = tr(libDragging ? "lib.trash_drop" : "lib.trash");
        SpUi.text(g, font, SpUi.fit(font, tt, (int) iw - 8), ix + (iw - font.width(SpUi.fit(font, tt, (int) iw - 8))) / 2f, ty + 6,
                overTrash ? SpUi.WHITE : libDragging ? SpUi.RED : SpUi.DIM);
        hit(ix, ty, iw, th, null);
        drops.add(new Drop(ix, ty, iw, th, null, true));

        // 清單
        listX = x + 4;
        listY = cy;
        listW = w - 8;
        listH = ty - 4 - cy;
        if (listH < 18) return;
        List<SpLibrary.Entry> list = SpLibrary.entries();
        float rh = 18, total = list.size() * rh;
        libScroll = Math.clamp(libScroll, 0f, Math.max(0f, total - listH));
        if (list.isEmpty()) {
            para(g, tr(SpLibrary.cwd.isEmpty() ? "lib.empty_root" : "lib.empty_dir"), ix, cy + 2, iw, SpUi.DIM);
            return;
        }
        g.enableScissor((int) listX, (int) listY, (int) (listX + listW), (int) (listY + listH));
        for (int i = 0; i < list.size(); i++) {
            float ry = listY + i * rh - libScroll;
            if (ry + rh <= listY || ry >= listY + listH) continue;
            SpLibrary.Entry e = list.get(i);
            float y0 = Math.max(ry, listY), y1 = Math.min(ry + rh, listY + listH);
            boolean hv = mx >= listX && mx < listX + listW && my >= y0 && my < y1;
            boolean dragged = libDragging && libPress != null && libPress.path().equals(e.path());
            boolean dropHere = libDragging && e.dir() && hv && !dragged;
            if (dropHere) SpUi.card(g, listX, ry + 1, listW, rh - 2, 5, SpUi.ACCBG, SpUi.ACC);
            else if (hv && !libDragging) SpUi.round(g, listX, ry + 1, listW, rh - 2, 5, SpUi.S2);
            float ax = listX + 5;
            int fg = dragged ? SpUi.DIM : SpUi.FG;
            if (e.dir()) {
                SpUi.round(g, ax, ry + 4, 5, 3, 1, dragged ? SpUi.DIM : SpUi.YEL);
                SpUi.round(g, ax, ry + 6, 10, 8, 1.5f, dragged ? SpUi.DIM : SpUi.YEL);
            } else {
                SpUi.round(g, ax + 1, ry + 4, 9, 9, 2, dragged ? SpUi.DIM : SpUi.ACC);
            }
            String dm = e.dir() ? "" : e.sx() > 0 ? e.sx() + "×" + e.sy() + "×" + e.sz() : tr("lib.broken");
            float dw = font.width(dm);
            SpUi.text(g, font, SpUi.fit(font, e.name(), (int) (listW - 22 - dw - 8)), ax + 15, ry + 5, fg);
            if (!dm.isEmpty()) SpUi.text(g, font, dm, listX + listW - 5 - dw, ry + 5, SpUi.DIM);
            hit(listX, y0, listW, y1 - y0, () -> {
                libPress = e;
                libPressX = clickX;
                libPressY = clickY;
                libDragging = false;
            });
            rowGeo.add(new Row(listX, y0, listW, y1 - y0, e));
            if (e.dir() && !dragged) drops.add(new Drop(listX, y0, listW, y1 - y0, e.path(), false));
            if (hv && !libDragging && nameMode == 0) {
                tip = e.dir() ? List.of(Component.literal(tr("lib.folder_tip", e.name())), Component.literal(tr("lib.folder_actions")))
                        : List.of(Component.literal(e.name()), Component.literal(tr("lib.file_size", dm)),
                        Component.literal(tr("lib.file_actions")));
            }
        }
        g.disableScissor();
        if (total > listH) {
            float sh = Math.max(14, listH * listH / total);
            float sy = listY + (listH - sh) * (libScroll / (total - listH));
            SpUi.round(g, listX + listW - 2, sy, 2, sh, 1, SpUi.LINE2);
        }
    }

    private boolean nameBoxHit(double mx, double my) {
        return mx >= nameBX && my >= nameBY && mx < nameBX + nameBW && my < nameBY + nameBH;
    }

    private void startName(int mode, String text, SpLibrary.Entry e, SpClip c) {
        nameMode = mode;
        nameText = text;
        nameEntry = e;
        nameClip = c;
        searchFocus = false;
        libOpen = true;
        drawerOpen = false;
    }

    private void cancelName() {
        nameMode = 0;
        nameText = "";
        nameEntry = null;
        nameClip = null;
    }

    private void commitName() {
        int mode = nameMode;
        String n = nameText.isBlank() ? tr(mode == 2 ? "lib.default_folder" : "lib.untitled") : nameText;
        String err = switch (mode) {
            case 1 -> nameClip == null ? null : SpLibrary.save(n, nameClip);
            case 2 -> SpLibrary.newFolder(n);
            case 3 -> nameEntry == null ? null : SpLibrary.rename(nameEntry, n);
            default -> null;
        };
        if (err != null) SpEditorClient.toast(err);
        else if (mode == 1) SpEditorClient.toast(tr("msg.saved", SpLibrary.clean(n)));
        cancelName();
    }

    /** 「存選取」：先從 client 的世界讀出來（看不到的區塊會是空氣），再問名字 */
    private void startSave() {
        if (selA == null) {
            SpEditorClient.toast(tr("msg.select_first"));
            return;
        }
        BlockPos b = selEnd();
        if (SpClip.volume(selA, b) > LOAD_MAX) {
            SpEditorClient.toast(tr("msg.range_too_large", LOAD_MAX));
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        SpClip c = SpClip.read(mc.level, selA, b);
        if (c.nonAir == 0) {
            SpEditorClient.toast(tr("msg.selection_empty"));
            return;
        }
        startName(1, "", null, c);
    }

    /** 放開滑鼠：拖了 = 丟到放開的地方（資料夾 / 上一層 / 垃圾桶），沒拖 = 點一下 */
    private void libRelease(double mx, double my) {
        SpLibrary.Entry e = libPress;
        boolean dragged = libDragging;
        libPress = null;
        libDragging = false;
        if (dragged) {
            for (Drop d : lastDrops) {
                if (!d.in(mx, my)) continue;
                String err;
                if (d.trash()) {
                    err = SpLibrary.delete(e);
                    if (err == null) SpEditorClient.toast(tr("msg.deleted", e.name()));
                } else err = SpLibrary.move(e, d.dest());
                if (err != null) SpEditorClient.toast(err);
                return;
            }
            return;
        }
        if (e.dir()) {
            SpLibrary.enter(e);
            libScroll = 0;
        } else loadEntry(e);
    }

    /** 點存檔：讀出來當剪貼簿（client 預覽 + 上傳給 server），切到貼上 */
    private void loadEntry(SpLibrary.Entry e) {
        try {
            byte[] data = SpLibrary.read(e.path());
            SpClip c = SpClipIO.decode(data, LOAD_MAX);
            clip = c;
            rot = 0;
            mirror = 0;
            SpEditorClient.clipX = c.sx;
            SpEditorClient.clipY = c.sy;
            SpEditorClient.clipZ = c.sz;
            upload(data);
            enterPaste();
            SpEditorClient.toast(tr("msg.loaded", e.name()));
        } catch (SpClipIO.ClipException ex) {
            SpEditorClient.toast(I18n.get(ex.key, (Object[]) ex.args));
        } catch (Exception ex) {
            SpEditorClient.toast(tr("msg.read_failed", SpLibrary.why(ex)));
        }
    }

    /** 切成好幾份傳給 server（一份最多 SpClipUpload.PART 位元組） */
    private static void upload(byte[] data) {
        int id = ++uploadCounter, part = SpClipUpload.PART;
        int parts = Math.max(1, (data.length + part - 1) / part);
        for (int i = 0; i < parts; i++) {
            int from = i * part, to = Math.min(data.length, from + part);
            ClientPacketDistributor.sendToServer(new SpClipUpload(id, i, parts, Arrays.copyOfRange(data, from, to)));
        }
    }

    // 最下面：狀態列（照對話編輯器的藍色那一條）

    private void drawStatusBar(GuiGraphicsExtractor g, int mx, int my) {
        float y = height - 12;
        g.fill(0, (int) y, width, height, SpUi.ACC2);
        hit(0, y, width, 12, null);
        StringBuilder sb = new StringBuilder(tr(TOOL_NAME_KEYS[tool]));
        if (tool == T_BRUSH) sb.append(" · ").append(tr(SHAPE_NAME_KEYS[shape])).append(" · ").append(tr(SPECIAL_NAME_KEYS[special]))
                .append(" · ").append(size).append(" × ").append(brushH());
        if (tool == T_PILLAR) sb.append(" · ").append(tr(pillarRound ? "form.circle" : "shape.cube")).append(" · ").append(tr("status.pillar_width", size));
        if (tool == T_FILL) sb.append(" · ").append(tr(fillMode == 0 ? "fill.box" : "fill.flood")).append(" · ").append(tr(SPECIAL_NAME_KEYS[special]));
        if (tool == T_SHAPE) {
            sb.append(" · ").append(tr(FORM_NAME_KEYS[shForm]));
            if (shForm == S_CIRC) sb.append(" · ").append(tr(DIR_NAME_KEYS[shDir]));
            if (shForm >= S_BOX) sb.append(" · ").append(tr(shHollow ? "shape.hollow" : "special.solid"));
            sb.append(" · ").append(tr(SPECIAL_NAME_KEYS[special]));
        }
        if ((tool == T_BRUSH || tool == T_FILL || tool == T_PILLAR || tool == T_SHAPE) && density < 100) sb.append(" · ").append(tr("status.density", density));
        if (tool != T_PICK && tool != T_PASTE) sb.append(" · ").append(tr(erase ? "top.erase" : "top.draw"));
        sb.append(" · ").append(airOn ? (hoverAir ? tr("status.air_on_dist", airDist) : tr("status.air_on")) : tr("status.air_off"));
        SpUi.text(g, font, sb.toString(), 8, y + 2, SpUi.WHITE);

        String right = tr("status.undo_count", SpEditorClient.undo);
        float rx = width - 8 - font.width(right);
        if (SpEditorClient.pending > 0) {
            String stop = tr("status.stop");
            float sw = font.width(stop) + 10;
            float sx = width - 6 - sw;
            boolean hv = in(mx, my, sx, y + 1, sw, 10);
            SpUi.round(g, sx, y + 1, sw, 10, 5, hv ? 0x55FFFFFF : 0x33FFFFFF);
            SpUi.text(g, font, stop, sx + 5, y + 2, SpUi.WHITE);
            hit(sx, y, sw, 12, () -> send(SpEditAction.simple(SpEditAction.CANCEL)));
            right = tr("status.pending", SpEditorClient.pending) + " · " + right;
            rx = sx - 8 - font.width(right);
        }
        SpUi.text(g, font, right, rx, y + 2, SpUi.WHITE);

        if (hover != null) {
            Minecraft mc = Minecraft.getInstance();
            BlockPos p = hover.getBlockPos();
            String mid = p.getX() + ", " + p.getY() + ", " + p.getZ();
            if (mc.level != null) mid += "  " + mc.level.getBlockState(p).getBlock().getName().getString();
            float leftEnd = 8 + font.width(sb.toString()) + 16;
            float mxp = Math.max(leftEnd, (width - font.width(mid)) / 2f);
            if (mxp + font.width(mid) < rx - 12) SpUi.text(g, font, mid, mxp, y + 2, 0xFFE6F2FF);
        }
    }

    private void drawToast(GuiGraphicsExtractor g) {
        long age = System.currentTimeMillis() - SpEditorClient.msgAt;
        if (SpEditorClient.msg.isEmpty() || age > 3500) return;
        float a = age > 3000 ? 1f - (age - 3000) / 500f : Math.min(1f, age / 120f);
        String s = SpEditorClient.msg;
        float w = font.width(s) + 20, x = (width - w) / 2f, y = topY + (1f - SpUi.ease(Math.min(1f, age / 200f))) * -6f;
        SpUi.card(g, x, y, w, 18, 9, SpUi.alpha(SpUi.S2, a), SpUi.alpha(SpUi.LINE2, a));
        if (a > 0.05f) SpUi.text(g, font, s, x + 10, y + 5, SpUi.alpha(SpUi.FG, a));
    }

    private void drawHelp(GuiGraphicsExtractor g, int mx, int my) {
        float a = SpUi.ease(helpT);
        g.fill(0, 0, width, height, SpUi.alpha(0x88000000, a));
        String[] keys = {
                "move", "look", "cancel", "overview", "tools", "draw_erase", "block_orient", "size_density",
                "box_fill", "pillar", "shape", "air", "mode", "pick", "catalog",
                "undo_redo", "select", "paste", "library", "close"
        };
        float w = Math.min(width - 40, 380), h = 30 + keys.length * 13;
        float x = (width - w) / 2f, y = (height - h) / 2f + (1f - a) * 10f;
        SpUi.card(g, x, y, w, h, 14, SpUi.alpha(SpUi.BG2, a), SpUi.alpha(SpUi.LINE, a));
        if (a < 0.3f) return;
        SpUi.text(g, font, tr("help.title"), x + 14, y + 10, SpUi.FG);
        float ry = y + 26;
        for (String k : keys) {
            SpUi.text(g, font, SpUi.fit(font, tr("help.k." + k), 86), x + 14, ry, SpUi.FG2);
            SpUi.text(g, font, SpUi.fit(font, tr("help.v." + k), (int) (w - 118)), x + 104, ry, SpUi.FG);
            ry += 13;
        }
        hit(0, 0, width, height, () -> help = false);
    }

    // ── 世界裡的預覽 ───────────────────────────────────────────

    private static final float[] COL_ACC = {0x37 / 255f, 0x94 / 255f, 1f};
    private static final float[] COL_RED = {0xf1 / 255f, 0x4c / 255f, 0x4c / 255f};
    private static final float[] COL_YEL = {0xdc / 255f, 0xdc / 255f, 0xaa / 255f};
    private static final float[] COL_WHITE = {1f, 1f, 1f};

    private static final BlockDisplayContext BLOCK_DISPLAY_CTX = BlockDisplayContext.create();
    private final BlockModelRenderState ghostBlockState = new BlockModelRenderState();

    void renderWorld(SubmitCustomGeometryEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        PoseStack ps = e.getPoseStack();
        Vec3 cam = e.getLevelRenderState().cameraRenderState.pos;
        SubmitNodeCollector collector = e.getSubmitNodeCollector();
        float lw = Math.max(1.0f, mc.gameRenderer.gameRenderState().windowRenderState.appropriateLineWidth);

        // 方向性方塊（階梯、半磚、原木等）即時 3D 朝向預覽
        BlockState effBlock = effectiveCurrent();
        if (!erase && target != null && hasBlockProps(effBlock)
                && (tool == T_BRUSH || tool == T_PILLAR || tool == T_SHAPE && shA == null)) {
            ps.pushPose();
            ps.translate(target.getX() - cam.x + 0.5, target.getY() - cam.y + 0.5, target.getZ() - cam.z + 0.5);
            ps.scale(0.94f, 0.94f, 0.94f);
            ps.translate(-0.5, -0.5, -0.5);
            mc.getBlockModelResolver().update(ghostBlockState, effBlock, BLOCK_DISPLAY_CTX);
            ghostBlockState.submit(ps, collector, LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0);
            ps.popPose();
            ghostBlockState.clear();
        }

        // 貼上：半透明感的縮小方塊（太大只畫外框）
        if (tool == T_PASTE && target != null && clip != null && SpEditorClient.clipX > 0) {
            ensureGhost();
            if (gCount > 0) {
                for (int i = 0; i < gCount; i++) {
                    ps.pushPose();
                    ps.translate(target.getX() + gx[i] - cam.x + 0.5, target.getY() + gy[i] - cam.y + 0.5, target.getZ() + gz[i] - cam.z + 0.5);
                    ps.scale(0.92f, 0.92f, 0.92f);
                    ps.translate(-0.5, -0.5, -0.5);
                    mc.getBlockModelResolver().update(ghostBlockState, gs[i], BLOCK_DISPLAY_CTX);
                    ghostBlockState.submit(ps, collector, LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0);
                    ps.popPose();
                }
                ghostBlockState.clear();
            }
        }

        // 先拍下目前狀態快照，避免延遲執行的 CustomGeometryRenderer 讀到變動狀態
        final int curTool = tool, curShape = shape, curSize = size, curBrushH = brushH(), curFillMode = fillMode;
        final boolean curErase = erase, curPillarRound = pillarRound;
        final BlockPos hoverPos = hover != null ? hover.getBlockPos() : null;
        final BlockPos targetPos = target;
        final BlockPos pBase = pillarBase;
        final int pTop = pillarTop;
        final BlockPos sA = selA, sB = selB, sEnd = selEnd();
        final BlockPos bA = boxA, bB = boxB;
        final int bTop = boxTop;
        final BlockPos fA = shA, fB = shB, fLive = shLive;
        final int fForm = shForm, fDir = shDir, fR = shR, fTop = shTop, fLiveR = shLiveR, fLiveAxis = shLiveAxis;
        final int cX = SpEditorClient.clipX, cY = SpEditorClient.clipY, cZ = SpEditorClient.clipZ, cRot = rot, cMir = mirror;

        ps.pushPose();
        ps.translate(-cam.x, -cam.y, -cam.z);
        float[] col = curErase ? COL_RED : COL_ACC;
        collector.submitCustomGeometry(ps, RenderTypes.linesTranslucent(), (pose, vc) -> {
            if (hoverPos != null && curTool != T_PASTE) box(pose, vc, hoverPos, hoverPos, COL_WHITE, 0.55f, lw);
            switch (curTool) {
                case T_BRUSH -> { if (targetPos != null) brushOutline(pose, vc, targetPos, curShape, curSize, curBrushH, col, lw); }
                case T_FILL -> {
                    if (curFillMode == 0 && bA != null) boxSteps(pose, vc, bA, bB, bTop, hoverPos, col, lw);
                    else if (hoverPos != null) box(pose, vc, hoverPos, hoverPos, col, 0.9f, lw);
                }
                case T_PILLAR -> {
                    int shp = curPillarRound ? SpShape.CYLINDER : SpShape.CUBE;
                    if (pBase != null) {
                        brushOutline(pose, vc, pBase, shp, curSize, 1, col, lw);
                        brushOutline(pose, vc, new BlockPos(pBase.getX(), pTop + 1, pBase.getZ()), shp, curSize, 1, col, lw);
                    } else if (targetPos != null) brushOutline(pose, vc, targetPos, shp, curSize, 1, col, lw);
                }
                case T_SHAPE -> shapePreview(pose, vc, targetPos, fA, fB, fLive, fForm, fDir, fR, fTop, fLiveR, fLiveAxis, col, lw);
                case T_SELECT -> {
                    if (bA != null) boxSteps(pose, vc, bA, bB, bTop, hoverPos, COL_YEL, lw);
                    else if (sA != null) box(pose, vc, sA, sEnd, COL_YEL, 0.95f, lw);
                }
                case T_PASTE -> {
                    if (targetPos != null && cX > 0) {
                        SpTransform t = new SpTransform(cX, cY, cZ, cRot, cMir);
                        BlockPos a = targetPos.offset(t.offX(0), 0, t.offZ(0));
                        BlockPos b = a.offset(t.nx - 1, t.sy - 1, t.nz - 1);
                        box(pose, vc, a, b, COL_ACC, 0.95f, lw);
                    }
                }
                default -> { }
            }
            if (curTool != T_SELECT && sA != null && sB != null) box(pose, vc, sA, sB, COL_YEL, 0.35f, lw);
        });
        ps.popPose();
    }

    /** 三步驟框盒子的線：第 2 步 = 底面跟著滑鼠，第 3 步 = 整個盒子 + 淡淡的底面 */
    private static void boxSteps(PoseStack.Pose pose, VertexConsumer vc, BlockPos bA, BlockPos bB, int bTop, BlockPos hoverPos, float[] col, float lw) {
        if (bB != null) {
            box(pose, vc, bA, new BlockPos(bB.getX(), bTop, bB.getZ()), col, 0.95f, lw);
            box(pose, vc, bA, bB, col, 0.35f, lw);
        } else {
            BlockPos h = hoverPos != null ? hoverPos : bA;
            box(pose, vc, bA, new BlockPos(h.getX(), bA.getY(), h.getZ()), col, 0.9f, lw);
        }
    }

    /** 形狀放置的線：第 1 步 = 滑鼠那格，第 2 步 = 跟著滑鼠的外框 / 圓，第 3 步 = 整個形狀 + 淡淡的底 */
    private static void shapePreview(PoseStack.Pose pose, VertexConsumer vc, BlockPos targetPos, BlockPos fA, BlockPos fB, BlockPos fLive,
                                     int fForm, int fDir, int fR, int fTop, int fLiveR, int fLiveAxis, float[] col, float lw) {
        if (fA == null) {
            if (targetPos != null) box(pose, vc, targetPos, targetPos, col, 0.9f, lw);
            return;
        }
        double cx = fA.getX() + 0.5, cy = fA.getY() + 0.5, cz = fA.getZ() + 0.5;
        if (fB == null) {
            if (fForm <= S_BOX) {
                box(pose, vc, fA, fLive != null ? fLive : fA, col, 0.9f, lw);
                return;
            }
            box(pose, vc, fA, fA, col, 0.5f, lw);
            double r = fLiveR + 0.5;
            if (fForm == S_BALL) {
                ellipse(pose, vc, cx, cy, cz, r, r, 1, col, lw);
                ellipse(pose, vc, cx, cy, cz, r, r, 0, col, lw);
                ellipse(pose, vc, cx, cy, cz, r, r, 2, col, lw);
            } else if (fDir == 0) {
                ellipse(pose, vc, cx, fA.getY(), cz, r, r, 1, col, lw);
                ellipse(pose, vc, cx, fA.getY() + 1, cz, r, r, 1, col, lw);
            } else if (fLiveAxis == 2) {
                ellipse(pose, vc, cx, cy, fA.getZ(), r, r, 2, col, lw);
                ellipse(pose, vc, cx, cy, fA.getZ() + 1, r, r, 2, col, lw);
            } else {
                ellipse(pose, vc, fA.getX(), cy, cz, r, r, 0, col, lw);
                ellipse(pose, vc, fA.getX() + 1, cy, cz, r, r, 0, col, lw);
            }
            return;
        }
        if (fForm != S_CIRC) {
            box(pose, vc, fA, new BlockPos(fB.getX(), fTop, fB.getZ()), col, 0.95f, lw);
            box(pose, vc, fA, fB, col, 0.35f, lw);
            return;
        }
        double r = fR + 0.5, y0 = Math.min(fA.getY(), fTop), y1 = Math.max(fA.getY(), fTop) + 1;
        ellipse(pose, vc, cx, y0, cz, r, r, 1, col, lw);
        ellipse(pose, vc, cx, y1, cz, r, r, 1, col, lw);
        line(pose, vc, cx + r, y0, cz, cx + r, y1, cz, col, 0.9f, lw);
        line(pose, vc, cx - r, y0, cz, cx - r, y1, cz, col, 0.9f, lw);
        line(pose, vc, cx, y0, cz + r, cx, y1, cz + r, col, 0.9f, lw);
        line(pose, vc, cx, y0, cz - r, cx, y1, cz - r, col, 0.9f, lw);
    }

    private static void ensureGhost() {
        if (gClip == clip && gRot == rot && gMirror == mirror) return;
        gClip = clip;
        gRot = rot;
        gMirror = mirror;
        SpClip c = clip;
        gCount = 0;
        if (c == null) return;
        // 只畫看得到的格子（六面都被方塊包住的裡面不畫），太多就只畫外框
        int vis = 0;
        for (int y = 0; y < c.sy && vis <= GHOST_MAX; y++)
            for (int z = 0; z < c.sz; z++)
                for (int x = 0; x < c.sx; x++)
                    if (ghostVisible(c, x, y, z)) vis++;
        if (vis > GHOST_MAX) return;
        SpTransform t = new SpTransform(c.sx, c.sy, c.sz, rot, mirror);
        gNx = t.nx;
        gNz = t.nz;
        gx = new int[vis];
        gy = new int[vis];
        gz = new int[vis];
        gs = new BlockState[vis];
        int n = 0;
        for (int y = 0; y < c.sy; y++) {
            for (int z = 0; z < c.sz; z++) {
                for (int x = 0; x < c.sx; x++) {
                    if (n >= vis || !ghostVisible(c, x, y, z)) continue;
                    BlockState s = c.get(x, y, z);
                    gx[n] = t.offX(t.rx(x, z));
                    gy[n] = y;
                    gz[n] = t.offZ(t.rz(x, z));
                    gs[n] = t.state(s);
                    n++;
                }
            }
        }
        gCount = n;
    }

    private static boolean ghostVisible(SpClip c, int x, int y, int z) {
        if (c.get(x, y, z).isAir()) return false;
        return ghostOpen(c, x - 1, y, z) || ghostOpen(c, x + 1, y, z) || ghostOpen(c, x, y - 1, z)
                || ghostOpen(c, x, y + 1, z) || ghostOpen(c, x, y, z - 1) || ghostOpen(c, x, y, z + 1);
    }

    private static boolean ghostOpen(SpClip c, int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= c.sx || y >= c.sy || z >= c.sz) return true;
        BlockState s = c.get(x, y, z);
        return s.isAir() || !s.canOcclude();
    }

    private static void box(PoseStack.Pose pose, VertexConsumer vc, BlockPos a, BlockPos b, float[] c, float alpha, float lw) {
        AABB bb = new AABB(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()),
                Math.max(a.getX(), b.getX()) + 1, Math.max(a.getY(), b.getY()) + 1, Math.max(a.getZ(), b.getZ()) + 1).inflate(0.004);
        lineBox(pose, vc, bb, c, alpha, lw);
    }

    private static void lineBox(PoseStack.Pose pose, VertexConsumer vc, AABB b, float[] c, float a, float lw) {
        double x0 = b.minX, y0 = b.minY, z0 = b.minZ, x1 = b.maxX, y1 = b.maxY, z1 = b.maxZ;
        line(pose, vc, x0, y0, z0, x1, y0, z0, c, a, lw);
        line(pose, vc, x1, y0, z0, x1, y0, z1, c, a, lw);
        line(pose, vc, x1, y0, z1, x0, y0, z1, c, a, lw);
        line(pose, vc, x0, y0, z1, x0, y0, z0, c, a, lw);
        line(pose, vc, x0, y1, z0, x1, y1, z0, c, a, lw);
        line(pose, vc, x1, y1, z0, x1, y1, z1, c, a, lw);
        line(pose, vc, x1, y1, z1, x0, y1, z1, c, a, lw);
        line(pose, vc, x0, y1, z1, x0, y1, z0, c, a, lw);
        line(pose, vc, x0, y0, z0, x0, y1, z0, c, a, lw);
        line(pose, vc, x1, y0, z0, x1, y1, z0, c, a, lw);
        line(pose, vc, x1, y0, z1, x1, y1, z1, c, a, lw);
        line(pose, vc, x0, y0, z1, x0, y1, z1, c, a, lw);
    }

    /** 筆刷外框：寬 w（X、Z）× 高 h（Y），以 t 為中心 */
    private static void brushOutline(PoseStack.Pose pose, VertexConsumer vc, BlockPos t, int shp, int w, int h, float[] c, float lw) {
        int lo = SpShape.lo(w), loY = SpShape.lo(h);
        double x0 = t.getX() + lo, y0 = t.getY() + loY, z0 = t.getZ() + lo;
        if (shp == SpShape.CUBE || w <= 2) {
            lineBox(pose, vc, new AABB(x0, y0, z0, x0 + w, y0 + h, z0 + w).inflate(0.004), c, 0.9f, lw);
            return;
        }
        double r = w / 2.0, ry = h / 2.0, cx = x0 + r, cy = y0 + ry, cz = z0 + r;
        if (shp == SpShape.SPHERE && h > 2) {
            ellipse(pose, vc, cx, cy, cz, r, r, 1, c, lw);
            ellipse(pose, vc, cx, cy, cz, r, ry, 0, c, lw);
            ellipse(pose, vc, cx, cy, cz, r, ry, 2, c, lw);
        } else {
            ellipse(pose, vc, cx, y0, cz, r, r, 1, c, lw);
            ellipse(pose, vc, cx, y0 + h, cz, r, r, 1, c, lw);
            line(pose, vc, cx + r, y0, cz, cx + r, y0 + h, cz, c, 0.9f, lw);
            line(pose, vc, cx - r, y0, cz, cx - r, y0 + h, cz, c, 0.9f, lw);
            line(pose, vc, cx, y0, cz + r, cx, y0 + h, cz + r, c, 0.9f, lw);
            line(pose, vc, cx, y0, cz - r, cx, y0 + h, cz - r, c, 0.9f, lw);
        }
    }

    /** 平面：0 = 直的（Z、Y）、1 = 水平（X、Z）、2 = 直的（X、Y）；ru = 水平半徑、rv = 第二軸半徑（直的那兩種 = 上下） */
    private static void ellipse(PoseStack.Pose pose, VertexConsumer vc, double cx, double cy, double cz, double ru, double rv, int plane, float[] c, float lw) {
        int n = Math.clamp((int) (Math.max(ru, rv) * 8), 24, 96);
        double px = 0, py = 0, pz = 0;
        for (int i = 0; i <= n; i++) {
            double a = i * Math.PI * 2 / n, u = Math.cos(a) * ru, v = Math.sin(a) * rv;
            double x = cx, y = cy, z = cz;
            switch (plane) {
                case 0 -> { z += u; y += v; }
                case 1 -> { x += u; z += v; }
                default -> { x += u; y += v; }
            }
            if (i > 0) line(pose, vc, px, py, pz, x, y, z, c, 0.9f, lw);
            px = x;
            py = y;
            pz = z;
        }
    }

    private static void line(PoseStack.Pose pose, VertexConsumer vc, double x1, double y1, double z1, double x2, double y2, double z2, float[] c, float alpha, float lw) {
        float nx = (float) (x2 - x1), ny = (float) (y2 - y1), nz = (float) (z2 - z1);
        float len = Mth.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-6f) return;
        nx /= len;
        ny /= len;
        nz /= len;
        vc.addVertex(pose, (float) x1, (float) y1, (float) z1).setColor(c[0], c[1], c[2], alpha).setNormal(pose, nx, ny, nz).setLineWidth(lw);
        vc.addVertex(pose, (float) x2, (float) y2, (float) z2).setColor(c[0], c[1], c[2], alpha).setNormal(pose, nx, ny, nz).setLineWidth(lw);
    }

    // ── 滑鼠 ────────────────────────────────────────────────────

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        double mx = e.x(), my = e.y();
        boolean left = e.isLeftMouse(), right = e.isRightMouse(), middle = e.isMiddleMouse();
        clickX = mx;
        clickY = my;
        if (help) {
            help = false;
            return true;
        }
        // 存檔欄：右鍵點檔案 / 資料夾 = 改名
        if (right) {
            for (Row r : lastRowGeo) {
                if (r.in(mx, my)) {
                    startName(3, r.e().name(), r.e(), null);
                    return true;
                }
            }
        }
        if (nameMode != 0 && left && !nameBoxHit(mx, my)) commitName();
        for (int i = lastHits.size() - 1; i >= 0; i--) {
            Hit h = lastHits.get(i);
            if (!h.in(mx, my)) continue;
            if (left) {
                searchFocus = false;
                if (h.act() != null) h.act().run();
            }
            return true;
        }
        searchFocus = false;
        if (right) {
            // 右鍵：拖 = 轉視角，沒拖就放開 = 取消（在 mouseReleased）
            rightDown = true;
            rightMoved = false;
            rightX = mx;
            rightY = my;
            return true;
        }
        if (middle || (left && (hasAltDown() || tool == T_PICK))) {
            pick();
            return true;
        }
        // 框選第 3 步：點哪裡都算確認（滑鼠可能指著天空）
        if (left && boxTool() && boxB != null) {
            confirmBox();
            return true;
        }
        // 形狀放置第 2、3 步：點哪裡都算（滑鼠可能指著天空）
        if (left && tool == T_SHAPE && shA != null) {
            shapeClick();
            return true;
        }
        if (!left || hover == null) return true;
        BlockPos hp = hover.getBlockPos();
        switch (tool) {
            case T_BRUSH -> {
                if (target == null) return true;
                leftDown = true;
                stroke = strokeCounter++;
                strokeSeed = ThreadLocalRandom.current().nextLong();
                lastStrokePos = null;
                sendBrush(target);
            }
            case T_FILL, T_SELECT -> {
                if (tool == T_FILL && fillMode == 1) {
                    send(action(SpEditAction.FLOOD, hp, null, 0, ThreadLocalRandom.current().nextLong(), erase, special));
                } else if (boxA == null) {
                    boxA = hp;
                    if (tool == T_SELECT) selA = selB = null;
                } else {
                    boxB = new BlockPos(hp.getX(), boxA.getY(), hp.getZ());
                    boxTop = boxA.getY();
                    boxManual = false;
                }
            }
            case T_PILLAR -> { if (target != null) startPillar(target); }
            case T_SHAPE -> {
                if (target == null) return true;
                shA = target;
                shB = null;
                shLive = target;
                shLiveR = 0;
            }
            case T_PASTE -> {
                if (SpEditorClient.clipX <= 0) SpEditorClient.toast(tr("msg.no_clipboard"));
                else if (target != null) send(action(SpEditAction.PASTE, target, null, 0, 0L, false, pasteAir ? 1 : 0));
            }
            default -> { }
        }
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        double mx = e.x(), my = e.y();
        if (e.isLeftMouse()) {
            leftDown = false;
            lastStrokePos = null;
            pillarBase = null;
            sliderDrag = 0;
            if (libPress != null) libRelease(mx, my);
        }
        if (e.isRightMouse() && rightDown) {
            if (!rightMoved) onRightClick();
            rightDown = false;
        }
        return true;
    }

    /** 右鍵點一下（沒拖）：取消現在在做的事 */
    private void onRightClick() {
        if (tool == T_PASTE) {
            setTool(pasteReturn == T_PASTE ? T_SELECT : pasteReturn);
        } else if (boxTool() && boxA != null || tool == T_SHAPE && shA != null) {
            resetSteps();
        } else if (tool == T_SELECT && selA != null) {
            selA = null;
            selB = null;
        }
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        double mx = e.x(), my = e.y();
        if (sliderDrag > 0 && e.isLeftMouse()) {
            dragSlider(mx);
            return true;
        }
        if (e.isLeftMouse() && libPress != null && !libDragging
                && Math.abs(mx - libPressX) + Math.abs(my - libPressY) > 4) libDragging = true;
        if (e.isRightMouse() && rightDown) {
            if (!rightMoved && Math.abs(mx - rightX) + Math.abs(my - rightY) <= 3) return true;
            rightMoved = true;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) mc.player.turn(dx * 3.0, dy * 3.0);
            return true;
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (sy == 0) return true;
        if (drawerT > 0.5f && tabW > 0 && mx >= tabX && mx < tabX + tabW && my >= tabY && my < tabY + tabH) {
            tabScroll -= (float) sy * 18f * 2f;
            return true;
        }
        if (gridVisible && mx >= gridX && mx < gridX + gridW && my >= gridY && my < gridY + gridH) {
            gridScroll -= (float) sy * 22f * 2f;
            return true;
        }
        if (drawerT > 0.5f && mx >= modX && mx < modX + modW && my >= modY && my < modY + modH) {
            modScroll -= (float) sy * 18f * 2f;
            return true;
        }
        if (libOpen && mx >= listX && mx < listX + listW && my >= listY && my < listY + listH) {
            libScroll -= (float) sy * 18f * 2f;
            return true;
        }
        for (Hit h : lastHits) if (h.in(mx, my)) return true;
        int d = sy > 0 ? 1 : -1;
        if (hasAltDown()) {
            airDist = Math.clamp(airDist + d, 2, 64);
            SpEditorClient.toast(tr("msg.air_dist", airDist));
        } else if (boxTool() && boxB != null && !hasShiftDown()) {
            boxManual = true;
            boxTop += d;
        } else if (tool == T_SHAPE && shB != null && !hasShiftDown()) {
            shManual = true;
            shTop = Math.clamp(shTop + d, shA.getY() - 256, shA.getY() + 256);
        } else if (hasShiftDown()) density = Math.clamp(density + d * 5, 1, 100);
        else if (overview && !hasControlDown()) camDist = Math.clamp(camDist * (d > 0 ? 0.85f : 1f / 0.85f), 4f, 160f);
        else if (tool == T_PASTE) rot = (rot + (d > 0 ? 1 : 3)) & 3;
        else size = Math.clamp(size + d, 1, MAX_WIDTH);
        return true;
    }

    // ── 鍵盤 ────────────────────────────────────────────────────

    @Override
    public boolean keyPressed(KeyEvent e) {
        int key = e.key();
        if (nameMode != 0) {
            if (key == InputConstants.KEY_ESCAPE) cancelName();
            else if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) commitName();
            else if (key == InputConstants.KEY_BACKSPACE) {
                if (!nameText.isEmpty()) nameText = nameText.substring(0, nameText.offsetByCodePoints(nameText.length(), -1));
            } else if (hasControlDown() && key == InputConstants.KEY_V) {
                String t = Minecraft.getInstance().keyboardHandler.getClipboard();
                if (t != null) nameText = (nameText + t.replace("\n", " ")).trim();
            } else if (hasControlDown() && key == InputConstants.KEY_A) nameText = "";
            return true;
        }
        if (searchFocus) {
            if (key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER || key == InputConstants.KEY_TAB) {
                searchFocus = false;
                return true;
            }
            if (key == InputConstants.KEY_BACKSPACE) {
                if (!search.isEmpty()) search = search.substring(0, search.offsetByCodePoints(search.length(), -1));
                gridScroll = 0;
                return true;
            }
            if (hasControlDown() && key == InputConstants.KEY_V) {
                String clipText = Minecraft.getInstance().keyboardHandler.getClipboard();
                if (clipText != null) search = (search + clipText.replace("\n", " ")).trim();
                gridScroll = 0;
                return true;
            }
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE) {
            if (help) help = false;
            else if (drawerOpen) drawerOpen = false;
            else if (boxB != null) boxB = null;
            else if (boxA != null) boxA = null;
            else if (shB != null) shB = null;
            else if (shA != null) shA = null;
            else if (tool == T_PASTE) onRightClick();
            else onClose();
            return true;
        }
        if (SpEditorClient.openKey != null && SpEditorClient.openKey.matches(e)) {
            onClose();
            return true;
        }
        if (hasControlDown()) {
            switch (key) {
                case InputConstants.KEY_Z -> { if (hasShiftDown()) redo(); else undo(); }
                case InputConstants.KEY_Y -> redo();
                case InputConstants.KEY_C -> copySelection();
                case InputConstants.KEY_V -> enterPaste();
                case InputConstants.KEY_F -> { drawerOpen = true; searchFocus = true; }
                default -> { return false; }
            }
            return true;
        }
        switch (key) {
            case InputConstants.KEY_1, InputConstants.KEY_2, InputConstants.KEY_3, InputConstants.KEY_4, InputConstants.KEY_5, InputConstants.KEY_6, InputConstants.KEY_7 -> {
                setTool(key - InputConstants.KEY_1);
                leftDown = false;
                pillarBase = null;
            }
            case InputConstants.KEY_V -> setOverview(!overview);
            case InputConstants.KEY_G -> toggleAir();
            case InputConstants.KEY_E -> erase = !erase;
            case InputConstants.KEY_TAB -> drawerOpen = !drawerOpen;
            case InputConstants.KEY_R -> {
                if (tool == T_PASTE) rot = (rot + 1) & 3;
                else rotateCurrent();
            }
            case InputConstants.KEY_F -> flipCurrent();
            case InputConstants.KEY_X -> mirror ^= 1;
            case InputConstants.KEY_Z -> mirror ^= 2;
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                if (boxTool() && boxB != null) confirmBox();
                else if (tool == T_SHAPE && shA != null) shapeClick();
                else fillSelection(erase);
            }
            case InputConstants.KEY_DELETE -> fillSelection(true);
            case InputConstants.KEY_UP, InputConstants.KEY_DOWN -> {
                if (boxTool() && boxB != null) {
                    boxManual = true;
                    boxTop += key == InputConstants.KEY_UP ? 1 : -1;
                    return true;
                }
                if (tool == T_SHAPE && shB != null) {
                    shManual = true;
                    shTop = Math.clamp(shTop + (key == InputConstants.KEY_UP ? 1 : -1), shA.getY() - 256, shA.getY() + 256);
                    return true;
                }
                if (selA == null) return true;
                BlockPos b = selEnd();
                selB = key == InputConstants.KEY_UP ? b.above() : b.below();
            }
            case InputConstants.KEY_LBRACKET -> size = Math.max(1, size - 1);
            case InputConstants.KEY_RBRACKET -> size = Math.min(MAX_WIDTH, size + 1);
            default -> { return false; }
        }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        int cp = e.codepoint();
        if (nameMode != 0) {
            if (!Character.isISOControl(cp) && cp != '§' && nameText.length() < 60) nameText += e.codepointAsString();
            return true;
        }
        if (!searchFocus) return false;
        if (Character.isISOControl(cp) || cp == '§') return true;
        search += e.codepointAsString();
        gridScroll = 0;
        return true;
    }
}
