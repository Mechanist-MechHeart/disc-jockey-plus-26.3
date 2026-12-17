# 🎧 Disc Jockey Plus · Fabric 26.3

> 在 Minecraft 里用**音符盒**演奏你的歌单 —— NBS / MIDI 歌曲播放、频谱可视化、88 键钢琴、歌词同步、导入导出一条龙。

**本仓库**是 [SQL-MC/DJP-2.x](https://github.com/SQL-MC/DJP-2.x) 在 **Minecraft 26.3 / Fabric** 上的可编译版本：修复构建问题、**同步上游 2.10.1 的全部修复**，并新增**一键生成投影**。

![游戏内界面](assets/screenshot-ui-v3.png)

| 项 | 值 |
|---|---|
| Minecraft | **26.3**（Fabric） |
| 加载器 | Fabric Loader ≥ 0.19.5 |
| 依赖 | [Fabric API](https://modrinth.com/mod/fabric-api) · [Cloth Config](https://modrinth.com/mod/cloth-config)（必需） · [ModMenu](https://modrinth.com/mod/modmenu)（可选） · [PianoLib](https://modrinth.com/mod/pianolib)（可选，88 键钢琴采样） |
| 协议 | MIT（[PianoLib](https://github.com/SQL-MC/PianoLib) 为 CC0） |

---

## 🎬 演示视频

[![点击观看演示视频](assets/demo-cover.jpg)](https://www.bilibili.com/video/BV1LqHc6pEZk)

> 📺 **[MC音符盒自动演奏mod（适配26.3）含一键生成投影](https://www.bilibili.com/video/BV1LqHc6pEZk)** —— Bilibili · UP主：**LOD-时雨**

---

## 📌 版本说明（废弃提醒）

| 版本 | 状态 | 说明 |
|---|---|---|
| **2.10.2** | ✅ **推荐使用** | 多层立体投影：音符盒向空中叠层（平地上最多约 **132 个**，脚下挖开几层可到 **181 个**）；沙子等重力音色方块固定在底层（地面层）；平地上可直接生成，不用再挖地/搭柱子 |
| 2.10.1 | ✅ 可用 | 同步上游 2.10.1（歌曲保存 / NBS 编辑器 / 自定义音色保存等修复）；GUI 采用作者新版布局，**导入 MIDI 路径提示在按钮正下方**；保留生成投影 |
| 2.9.4 | ✅ 可用 | 平面舞台投影 + **移除了非原版物品**（纯净原版体验） |
| 2.9.3 | ⚠️ 旧版 | 平面舞台投影（但含非原版的「唱片机投影器」物品） |
| 2.9.2 | ❌ **已废弃**（Release 已删除） | 3D 球壳投影布局有问题，很多音符盒被挡住/够不到，请勿使用 |
| 2.9.1 | ⚠️ 旧版 | 只有构建修复 + 界面重排，没有投影功能 |

> 2.9.2 的 Release 和 tag 已从仓库删除；**2.9.4** 起已移除模组自带的非原版物品，推荐使用最新版。

---

## ✨ 功能一览

### 🎵 播放
- 读取 `config/disc_jockey/songs/` 下的 **.nbs** 歌曲（也支持导入 .mid 转换）
- 歌单列表：**收藏星标**、就近置顶、**搜索**（支持中文/文件名模糊匹配）、双击播放
- 播放控制：**播放 / 暂停 / 停止 / 进度拖动 / 循环 / 变速（⚡）/ 变调（🎵）**
- 播放时自动敲击半径内的**音符盒**（生存模式；创造模式会自动提示原因）
- 音符盒**数量检测**（半径 8 格统计，判断当前曲目所需音符够不够）

### 📣 预览 & 全局广播
- **预览**：本地听效果，不消耗方块、不动游戏世界
- **全局播放**：管理员用 `playsound` 推给全服玩家，所有人同步听歌（需要 OP）

### 📝 歌词
- 自动解析歌曲自带的歌词文件
- 输出方式：**公屏 / 仅自己** 一键切换
- 歌词偏移 **±0.5 秒** 微调，自动保存到配置

### 📊 频谱可视化
- 5 种样式：**条形 / 镜像 / 环形 / 波形 / 粒子**
- 界面内实时渲染；退出界面后 **HUD 仍在显示**（守护线程驱动）
- 与官方 `SpectrumVisualizer` 数据链路打通，观感一致

### 🔁 导入 / 导出
- **导入 MIDI**（文件选择器，自动转 NBS）
- **导出 NBS**（从 GitHub 下载歌曲库 / 导出当前曲目）
- **导出 MIDI**（`.mid` 标准 MIDI 文件）
- **导出 WAV**（离线渲染成音频文件）

### 🎹 钢琴 & 编辑
- **88 键钢琴键盘界面**（默认 `P` 键）—— 配合 PianoLib 使用钢琴采样音色
- **音符盒编辑器**：可视化查看/修改歌曲音符
- **音符盒扫描**：一键统计周围音符盒

### 🧱 一键生成投影（本仓库新增）
音符盒的"音色"由**下方方块**决定（石=底鼓、沙=军鼓、玻璃=踩镲、木板=贝斯、黏土=长笛、金块=钟…），
所以以前每首歌都要手动摆方块、还要等它自己调音高。

> ⚠️ 早期 2.9.2 的 3D 球壳投影布局已废弃（很多方块够不到），详见 [DEPRECATED-2.9.2.md](DEPRECATED-2.9.2.md)。

现在可以直接让模组**按当前歌曲自动生成 Litematica 投影**，而且音符盒排成**多层立体舞台**：
底层音色方块贴着地面，往上每 3 格叠一层（音色方块 / 音符盒 / 留空一格），
因为原版音符盒**正上方必须是空气才会响**；所有音符盒都在伸手可及的范围内。
数量上限从原来单层的约 64 个提升到**平地上约 132 个**（把脚下挖开 1～3 层还能再多一层，最多 **181 个**）。

1. 在歌单里选一首歌 → 点底部 **「生成投影」**（或输入 `/discjockey schematic [歌名]`）
2. 模组算出这首歌需要的全部 **音色 + 音高** 组合，排成多层（每个音符盒**正下方**放对应音色方块），
   输出 `schematics/dj_<歌名>.litematic`
3. **沙子等会掉落的音色方块（军鼓用的沙子）只会放在最底层——地面层**，打印时不会悬空掉下来
4. 打开 Litematica 加载这个投影，把**橙色原点角块对齐到你脚下那格**
5. 用 **litematica-printer** 一键打印 → 站在舞台中间 → 回 DJP 点播放

**生成条件**：站在平地上就能直接生成（周围和头顶附近需要是空气，**不用再挖地或搭柱子**）。
玩家自己所在的一列、以及 **+X 方向的 1 格宽通道**会留空，打印完可以从通道直接走出去。
把脚下挖开几层后底层会自动下沉，多出一整层位置；想放更多音符盒就站到更空旷/挖开的地方再生成。
如果在空中生成，打印时请让投影**最底层贴住实体方块**（重力音色方块需要支撑）。

如果空位不够，聊天栏会提示还有多少音符放不下（换个更空旷的位置再生成即可）。

---

## 💻 指令

| 指令 | 作用 |
|---|---|
| `/discjockey` | 打开主界面 |
| `/discjockey schematic [歌名]` | **按歌曲生成投影**（不填歌名 = 当前播放/选中的歌） |
| `/discjockey help` | 查看全部子指令 |
| `/discjockey transpose <±半音>` | 移调 |
| `/discjockey status` | 查看播放/调音状态 |

### ⚙️ 配置
- 基于 **Cloth Config** 的图形化配置（ModMenu → Disc Jockey Plus）
- 收藏、歌词偏移、输出方式、频谱样式等自动保存

---

## ⌨️ 默认快捷键

| 键 | 功能 |
|---|---|
| `J` | 打开 / 关闭主界面 |
| `P` | 钢琴键盘界面 |
| `M` | 预览静音开关 |
| `L` | 循环播放开关 |
| `B` | DJ 模式 |
| `[` / `]` | 移调 −1 / +1 |

> 都能在「选项 → 控制 → 按键绑定 → Disc Jockey Plus」里改。

---

## 📦 安装

1. 安装 **Fabric Loader**（≥ 0.19.5）与 **Fabric API**
2. 安装 **Cloth Config**（必需），可选装 **ModMenu**（配置入口）、**PianoLib**（钢琴采样）
3. 把 `disc_jockey_plus-2.10.2.jar` 丢进 `mods/`
4. 进游戏按 `J` 打开界面，选歌 → 播放
5. 首次启动会生成 `config/disc_jockey/`，把 `.nbs` 歌曲放进去（或用界面里的「下载 NBS」）

### ⚠️ 注意事项
- **创造模式不能播放**：原版规则下创造模式无法敲击音符盒，模组会直接提示，切到生存即可
- **全局广播需要 OP**：靠 `playsound` 实现，普通玩家只能自己听
- **PianoLib 是可选的**：不装也能用，只是没有额外的钢琴音色
- 播放需要你**周围有音符盒**（可先用「音符盒」按钮检测数量）

---

## 🔨 从源码构建

环境要求：**JDK 25**、**Gradle 9.8.x**（仓库自带 wrapper）、Fabric Loom **1.18.x（非 remap 变体）**

```bash
./gradlew build
# 产物：build/libs/disc_jockey_plus-2.10.2.jar
```

> ⚠️ `gradle.properties` 里的 `org.gradle.java.home` 指向 JDK 25 的安装路径，**请按你自己机器修改**（或删掉该行、用 `JAVA_HOME`）。

为什么用 `net.fabricmc.fabric-loom` 而不是 `fabric-loom`？
因为 **Minecraft 26.1 起官方已取消混淆**，不再需要 yarn/mojmap 映射，也不再有 `remapJar`；依赖直接用 `implementation` 即可（详见 [Fabric 文档](https://docs.fabricmc.net/develop/loom/)）。

---

## 🛠 本仓库相对上游（v2.9.1 原版）的改动

### 1. 修复构建（原仓库拉下来直接编不了）
- `gradle.properties`：`org.gradle.java.home` 原来是作者本机的 `C:\Program Files\Java\jdk-25`，改为可配置/本机路径
- `build.gradle`：删除 `implementation files('D:/pianolib-1.0.3+DJP2.7.3.jar')`（硬编码的本地 jar）。
  **说明**：DJP 对 PianoLib 全部是**运行时反射调用**，没有任何编译期 import，所以编译不需要该 jar，
  运行时把 PianoLib 一起装进 mods 即可。

### 2. 同步上游 2.10.1（v2.10.1）
- 合并上游 2.10.1 全部改动：**歌曲保存错误修复**、**NBS 编辑器修复**、**自定义音色无法保存修复**、**红石轨导出**、**新图标 GUI**
- 主界面采用作者的新版布局；**「导入 MIDI」的路径提示回到按钮正下方**（此前误放在「全局播放」下方，感谢原作者 SQL_Minecraft 指正）
- 保留本仓库的「生成投影」按钮（底部，位于导出 WAV 右侧）

### 4. 移除非原版物品（v2.9.4）
- 删除上游自带的 **「唱片机投影器」（`jukebox_projector`）** 物品：`JukeboxProjectorItem` 类、物品注册、创造页标签 `DiscJockeyCreativeTab`、配方、模型/贴图，以及 40 个语言文件里的对应词条
- 现在模组**不新增任何物品**，只使用原版音符盒/方块，纯净原版体验

### 3. 新增「生成投影」（`SchematicExporter`，v2.9.3+）
- 新增 `SchematicExporter`：解析当前歌曲的 (音色, 音高) 组合，生成 Litematica `.litematic`
- **v2.10.2 起改为多层立体舞台**：底层音色方块贴地，往上每 3 格叠一层
  （音色方块 / 音符盒 / 留空一格，音符盒上方必须是空气才会响），
  同一首曲子能放下更多音符盒（平地约 132 个，挖开脚下几层最多 181 个，旧版单层约 64 个）
- 沙子等重力音色方块固定放在**最底层（地面层）**，打印时不会悬空掉落
- 玩家所在列与 +X 方向 1 格宽通道留空，打印完可直接走出
- 界面新增按钮 **「生成投影」**；指令新增 `/discjockey schematic [歌名]`
- 投影原点对齐到"玩家脚下那格"，把橙色角块放到脚下即可用 printer 一键打印

---

## 📄 许可证与致谢

- 本项目沿用上游 **MIT** 许可证，见 [LICENSE](LICENSE)
- 原始作者：**SQL_MC**、**SRomanceS**（coders）、**SemmieDev**、**EnderKill98**（contributors）
- 本仓库维护：**Cetacea** —— 26.3 构建修复 + 投影生成
- 钢琴采样库：[PianoLib](https://github.com/SQL-MC/PianoLib)（CC0）
- 上游项目：[Disc Jockey Plus](https://modrinth.com/mod/disc-jockey-plus) / [GitHub](https://github.com/SQL-MC/DJP-2.x)

> 这不是 Mojang / Microsoft 官方项目。

---

## 🌐 English Summary

**Disc Jockey Plus** for **Minecraft 26.3 / Fabric** — play note-block songs from NBS/MIDI files, with a song browser (favorites + search), playback controls (pause/stop/seek/loop/speed/transpose), lyric sync (public/private + offset), 5 spectrum visualizer styles (also shown on the HUD), MIDI import & NBS/MIDI/WAV export, an 88-key piano GUI, a note-block song editor, and **one-click Litematica schematic generation** for the selected song.

This fork is a rebuild of [SQL-MC/DJP-2.x](https://github.com/SQL-MC/DJP-2.x) that:
1. fixes the hardcoded JDK path and the local PianoLib jar dependency (it is only used via reflection at runtime),
2. **syncs upstream 2.10.1** (song-save fix, NBS editor fixes, custom-tone save fix, redstone-track export, new GUI),
3. **adds schematic export** (`SchematicExporter` / `/discjockey schematic`): builds a **multi-storey** note-block stage a song needs (instrument blocks under each note block, correct pitches, note blocks stacked into the air within vanilla reach, gravity instrument blocks kept on the bottom layer), ready to print with litematica-printer.

Requirements: Fabric Loader ≥ 0.19.5, Fabric API, Cloth Config; optional: ModMenu, PianoLib.
Build with **JDK 25** and Gradle 9.8.x (Loom non-remap variant). Licensed MIT.
