package com.blackberry.spbuilding.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 方塊目錄：第一層 = 模組（Minecraft、Yuushya、Create…，名字用模組自己的顯示名稱），
 * 第二層 = 那個模組的方塊出現在哪些創造模式分頁（原版：建築方塊、彩色方塊、自然方塊…），
 * 沒有物品 / 不在任何分頁的方塊放「其他」。其他模組的方塊自動進來，不用設定。
 */
final class SpBlockCatalog {

    record Entry(Block block, ItemStack icon, String name, String id, String key) {}

    static final class Group {
        final String label;
        final List<Entry> list = new ArrayList<>();
        final Set<Block> has = new HashSet<>();
        Group(String label) { this.label = label; }
        void add(Entry e) { if (has.add(e.block())) list.add(e); }
    }

    static final class ModCat {
        final String ns, name;
        final List<Group> groups = new ArrayList<>();
        final List<Entry> all = new ArrayList<>();
        ModCat(String ns, String name) { this.ns = ns; this.name = name; }
    }

    static List<ModCat> mods = List.of();
    private static final Map<Block, Entry> ENTRIES = new HashMap<>();
    private static boolean built;
    private static String builtLang = "";

    private SpBlockCatalog() {}

    static void ensure() {
        String lang = Minecraft.getInstance().getLanguageManager().getSelected();
        if (!built || !lang.equals(builtLang)) build();
    }

    static void build() {
        Minecraft mc = Minecraft.getInstance();
        builtLang = mc.getLanguageManager().getSelected();
        ENTRIES.clear();
        Map<String, ModCat> byNs = new LinkedHashMap<>();
        Set<Block> seen = new HashSet<>();
        try {
            if (mc.player != null && mc.level != null) {
                CreativeModeTabs.tryRebuildTabContents(mc.player.connection.enabledFeatures(), true, mc.level.registryAccess());
            }
        } catch (Exception ignored) {
            // 分頁內容建不起來就全部放「其他」
        }
        for (CreativeModeTab tab : CreativeModeTabs.allTabs()) {
            if (tab.getType() != CreativeModeTab.Type.CATEGORY) continue;
            String label = tab.getDisplayName().getString();
            Map<String, Group> local = new HashMap<>();
            for (ItemStack st : tab.getDisplayItems()) {
                if (!(st.getItem() instanceof BlockItem bi)) continue;
                Block b = bi.getBlock();
                if (b.defaultBlockState().isAir()) continue;
                String ns = BuiltInRegistries.BLOCK.getKey(b).getNamespace();
                ModCat cat = byNs.computeIfAbsent(ns, SpBlockCatalog::newMod);
                Group g = local.computeIfAbsent(ns, k -> {
                    Group ng = new Group(label);
                    cat.groups.add(ng);
                    return ng;
                });
                Entry e = entry(b);
                g.add(e);
                if (seen.add(b)) cat.all.add(e);
            }
        }
        Map<String, Group> others = new HashMap<>();
        for (Block b : BuiltInRegistries.BLOCK) {
            if (seen.contains(b) || b.defaultBlockState().isAir()) continue;
            String ns = BuiltInRegistries.BLOCK.getKey(b).getNamespace();
            ModCat cat = byNs.computeIfAbsent(ns, SpBlockCatalog::newMod);
            Group g = others.computeIfAbsent(ns, k -> new Group(I18n.get("berry_sp_building.catalog.other")));
            Entry e = entry(b);
            g.add(e);
            cat.all.add(e);
            seen.add(b);
        }
        for (Map.Entry<String, Group> en : others.entrySet()) byNs.get(en.getKey()).groups.add(en.getValue());
        List<ModCat> list = new ArrayList<>(byNs.values());
        list.sort((a, b) -> {
            if (a.ns.equals("minecraft") != b.ns.equals("minecraft")) return a.ns.equals("minecraft") ? -1 : 1;
            return a.name.compareToIgnoreCase(b.name);
        });
        mods = list;
        built = true;
    }

    private static ModCat newMod(String ns) {
        String name = ModList.get().getModContainerById(ns).map(c -> c.getModInfo().getDisplayName()).orElse(ns);
        if (ns.equals("minecraft")) name = "Minecraft";
        return new ModCat(ns, name);
    }

    static Entry entry(Block b) {
        return ENTRIES.computeIfAbsent(b, blk -> {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(blk);
            ItemStack icon = blk.asItem() == Items.AIR ? ItemStack.EMPTY : new ItemStack(blk);
            String name = blk.getName().getString();
            return new Entry(blk, icon, name, id.toString(), (name + " " + id).toLowerCase(Locale.ROOT));
        });
    }

    /** 搜尋：名稱或 id，空白分開的每個字都要有 */
    static List<Entry> search(String q) {
        String[] words = q.toLowerCase(Locale.ROOT).trim().split("\\s+");
        List<Entry> out = new ArrayList<>();
        for (ModCat m : mods) {
            for (Entry e : m.all) {
                boolean ok = true;
                for (String w : words) {
                    if (!w.isEmpty() && !e.key().contains(w)) { ok = false; break; }
                }
                if (ok) out.add(e);
            }
        }
        return out;
    }
}
