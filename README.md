<div align="center">

<img src="src/main/resources/logo.png" alt="BerryCore: Building Tools Logo" width="180" />

# BerryCore: Building Tools
### 【黑莓】核心的建築工具

Press `B` and turn your entire world into a 3D canvas.  
A lightweight, real-time, in-game building editor for Minecraft 26.4.1 (beta) (NeoForge).

[![CurseForge](https://img.shields.io/badge/CurseForge-Mod%20Page-F16436?style=for-the-badge&logo=curseforge&logoColor=white)](https://www.curseforge.com/minecraft/mc-mods/berrycore-building-tools)
[![GitHub Release](https://img.shields.io/badge/GitHub-Release%200.1.0-5846B2?style=for-the-badge&logo=github&logoColor=white)](https://github.com/blackberry-76/berrycore-building-tools/releases/tag/0.1.0)
[![Minecraft](https://img.shields.io/badge/Minecraft-26.4.1-62B47A?style=for-the-badge)](https://www.minecraft.net/)
[![NeoForge](https://img.shields.io/badge/NeoForge-26.4.1.4--beta-D96B27?style=for-the-badge)](https://neoforged.net/)
[![Version](https://img.shields.io/badge/Source-0.2.0-7356C8?style=for-the-badge)](https://github.com/blackberry-76/berrycore-building-tools/tree/26.4.1-beta)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow?style=for-the-badge)](LICENSE)

**[English](#english)** • **[繁體中文](#繁體中文)** • **[Existing Release / 舊版下載](https://github.com/blackberry-76/berrycore-building-tools/releases/tag/0.1.0)**

</div>

---

**Source branches / 原始碼分支:** [1.21.1 (stable)](https://github.com/blackberry-76/berrycore-building-tools/tree/main) • [26.4.1 (beta)](https://github.com/blackberry-76/berrycore-building-tools/tree/26.4.1-beta)

> Experimental 26.4.1 port under testing. / 26.4.1 移植測試中。

## English

Tired of placing blocks one by one, yet finding external world editors too heavy and chat commands too tedious?  
**BerryCore: Building Tools** brings the fluidity of a modern 3D modeling workspace directly inside Minecraft with a clean dark UI and intuitive mouse controls — **standalone, zero dependencies, and engineered to keep your server lag-free.**

### Why BerryCore: Building Tools?

* **Fluid Overview Camera & Builder Flight**  
  Press `B` to enter the editor (automatically switches to Spectator mode and restores your previous mode on exit). Toggle the **Overview Camera (`V`)** to pull back smoothly into a third-person vantage point, scroll to zoom out with adaptive flight speed, and use `Shift + WASD` to pan horizontally at a locked altitude.
* **Lag-Free Batched Placement Engine**  
  Large edits should never freeze your world. All block operations are processed server-side under a strict **4ms per-tick budget**, smoothly handling millions of blocks while displaying live progress and a one-click **Stop** button on the status bar. Placements suppress block physics and drops, so sand stays put and fluids stay still.
* **64-Step Undo / Redo**  
  Continuous brush strokes merge cleanly into single steps, with up to **64 steps / 2,000,000 blocks** of Undo (`Ctrl+Z`) and Redo (`Ctrl+Y`).
* **Built-in Multilingual Support**  
  Full native support for **English, Traditional Chinese, and Simplified Chinese**, automatically synced with your Minecraft language setting.

### Seven Core Building Tools (Hotkeys `1`–`7`)

1. **Brush**  
   Cube, Sphere (ellipsoid), and Cylinder shapes with linked or independent Width/Height sliders and 1%–100% density control. Includes four specialized modes:
   * **Solid**: Replace or clear all blocks in range.
   * **Paint**: Replace existing blocks only while preserving air (ideal for terrain texturing). Toggle Erase (`E`) to turn it into a targeted block eraser.
   * **Surface**: Affect only the exposed outer layer.
   * **Cover**: Layer onto open spaces above solid ground (great for foliage and flowers), or scrape off the top layer in Erase mode.
2. **Fill**  
   Features an intuitive **3-step Box Fill** (pick two base corners → drag mouse vertically for height → click to confirm) and a **Flood Fill** supporting up to 500,000 connected blocks within a 96-block radius — complete with Surface and Cover modes.
3. **Pillar**  
   Click and drag upward on any block to raise round or square pillars layer by layer. Horizontal coordinates stay locked while dragging so shaky hands never skew your build.
4. **Shape**  
   Place **Floors, Walls (auto-snapped to E/W or N/S), Boxes, Flat/Vertical Circles, and Spheres** in either Solid or Hollow variants.
5. **Select**  
   3-step region selection with instant **Fill (`Enter`)**, **Clear (`Delete`)**, **Copy (`Ctrl+C`)**, or direct saving to your built-in Library.
6. **Paste**  
   Live 3D ghost preview (automatically culls hidden interior blocks for high FPS) with 90° rotation (`R`), X/Z flipping (`X` / `Z`), and a toggle for pasting with or without air.
7. **Pick**  
   Click any block to copy both the block and its exact state/orientation. Middle-click or `Alt + LMB` works from any tool.

### Built for Builders

* **Place in Air (`G`)**: Building floating islands or skybridges? Enable air placement to target open sky directly, and adjust distance (2–64 blocks) with `Alt + Scroll`.
* **Built-in Blueprint Library**: No structure blocks needed. Save selections as compact `.spb` files right in the sidebar — organize with folders, drag to move, right-click to rename, drag to trash to delete, and click any entry to preview and paste anywhere.
* **Modded Block Catalog (`Tab` / `Ctrl+F`)**: Automatically indexes vanilla and all installed modded blocks (Create, Yuushya, etc.) by mod and creative tab, with instant search by name or block ID.

### Requirements & Disclosure
* **Minecraft**: 26.4.1
* **Mod Loader**: NeoForge 26.4.1+
* **Permissions**: OP Level 2 required (enable cheats in singleplayer worlds)
* **Development Note**: This mod was developed with AI assistance.

---

## 繁體中文

> **按一下 `B`，把整個世界變成你的立體畫布。**  
> 專為 **Minecraft 26.4.1 (NeoForge)** 打造的輕量級遊戲內即時建圖編輯器。

厭倦了一格一格慢慢疊方塊，卻又覺得外部地圖編輯器太笨重、指令太難背嗎？  
**【黑莓】核心的建築工具**讓你不必離開遊戲，以極簡深色介面與直覺的滑鼠操作，在遊戲內直接享受如專業 3D 建模工具般的建築體驗——**零前置依賴、開箱即用，大範圍施工也不會卡頓。**

### 為什麼選擇【黑莓】核心的建築工具？

* **絲滑的俯瞰視角與建築飛控**  
  按下 `B` 即可進入編輯器（自動切換觀察者模式，關閉時自動還原）。開啟**俯瞰視角 (`V`)** 後，鏡頭會平滑拉升至後上方，滾輪可自由縮放視距，拉得越遠飛得越快；搭配 `Shift + WASD` 鎖定高度水平平移，從宏觀地形到微觀細節都能精準掌控。
* **不卡服的分批運算引擎**  
  大範圍施工最怕畫面瞬間凍住。本模組由伺服器端以**每 Tick 嚴格限時（4ms）分批放置**，一次改造上百萬格依然保持流暢；狀態列即時顯示剩餘進度，中途隨時可一鍵「停止」。所有放置皆不觸發物理更新與掉落，沙子不會塌、水不會亂流。
* **64 步復原 / 重做，大膽嘗試不怕手滑**  
  同一筆拖曳自動合併為一步，最高支援 **64 步 / 200 萬格** 的復原 (`Ctrl+Z`) 與重做 (`Ctrl+Y`)。
* **原生多語言支援**  
  內建**繁體中文、簡體中文、英文**三語介面，隨 Minecraft 遊戲語言設定自動切換。

### 七大建築工具（快捷鍵 `1`–`7`）

1. **筆刷 (Brush)**  
   支援方形、球形（橢球）、圓柱，寬度與高度可聯動或獨立微調，並支援 1%–100% 隨機密度。內建四種特殊模式：
   * **實心**：範圍內全部替換 / 清除。
   * **塗色**：只替換既有方塊、保留空氣（地形上色神器）；切換擦除 (`E`) 即變身只擦特定方塊的特殊橡皮擦。
   * **表面**：僅影響暴露在外的表層方塊。
   * **覆蓋**：自動鋪在地面上方的空格（撒花種草專用），擦除模式則一鍵刮除地表雜物。
2. **填滿 (Fill)**  
   提供直覺的**三步驟框選填滿**（點兩角定底面 → 上下移動滑鼠拉高度 → 點擊確認），以及最大 50 萬格、半徑 96 格的**智慧油漆桶**，同樣支援表面與覆蓋模式。
3. **柱子 (Pillar)**  
   按住方塊往上拉，圓柱或方柱立刻逐層長高；拖曳期間自動鎖定水平座標，手抖也不會歪。
4. **形狀 (Shape)**  
   內建**地板、牆面（自動對齊東西 / 南北）、方形、平放 / 直立圓形、球體**，支援實心與空心切換，蓋圓頂、拉城牆幾秒搞定。
5. **選取 (Select)**  
   三步驟快速框選區域，支援一鍵填滿 (`Enter`)、清空 (`Delete`)、複製 (`Ctrl+C`)，或直接存入右側素材庫。
6. **貼上 (Paste)**  
   即時 3D 鬼影預覽（自動剔除內部不可見方塊以維持高幀率），支援 `R` 旋轉 90°、`X` 左右翻轉、`Z` 前後翻轉，並可自由選擇是否連空氣一起貼。
7. **取色 (Pick)**  
   點擊方塊即可連同**方塊狀態與朝向**一併吸取；在任何工具下按滑鼠中鍵或 `Alt + 左鍵` 都能隨時快速取色。

### 專為建築師打磨的實用細節

* **憑空放置 (`G`)**：想在半空中起浮空島或搭空中橋樑？開啟憑空模式就能對著天空直接定位，`Alt + 滾輪` 自由調整前方距離（2–64 格）。
* **內建建築素材庫（存檔欄）**：不需結構方塊，一鍵將作品存成輕量壓縮的 `.spb` 檔；直接在右側欄位建資料夾、拖曳整理、右鍵改名、拖進垃圾桶刪除，點一下立刻叫出 3D 預覽隨處貼上。
* **全模組方塊目錄 (`Tab` / `Ctrl+F`)**：自動收錄原版與所有已安裝模組（如 Create、Yuushya 等）的方塊，依模組與創造模式分頁分類，支援名稱或 ID 即時搜尋。

### 環境需求與開發說明
* **Minecraft**：26.4.1
* **載入器**：NeoForge 26.4.1+
* **權限**：需要 OP 權限（等級 2，單人世界請開啟作弊）
* **開發說明**：本模組於開發過程中使用 AI 輔助製作。

---

## License / 授權

This project is licensed under the **[MIT License](LICENSE)**.  
本專案使用 **[MIT License](LICENSE)** 授權。
