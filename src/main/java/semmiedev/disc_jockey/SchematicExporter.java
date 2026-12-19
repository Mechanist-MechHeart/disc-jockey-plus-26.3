package semmiedev.disc_jockey;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 按当前歌曲生成 Litematica 投影（.litematic）：
 *  - 先把歌曲音符折叠到 Minecraft 的 25 个音高，并按 (音色, 音高) 去重
 *  - 首选「单层地面舞台」：音符盒铺在脚底同一层、音色方块在正下方（会替换脚下一层地面），
 *    全部音符盒都可见可点；放不下时才自动往空中加补充层
 *  - 音符盒正上方必须留空（原版规则：只有上方是空气，音符盒才会响），所以空中层之间高差 3 格
 *  - 会掉落的音色方块（沙子等重力方块）只放在最底层，避免打印时悬空掉下来
 *  - 玩家身体所在的柱子和一条 1 格宽的出口通道留空，避免打印后被方块封住
 *  - 输出的音符盒方块状态直接带上正确的 INSTRUMENT 与 NOTE（不依赖打印器/邻居更新）
 *  - 输出到 .minecraft/schematics/dj_<歌名>.litematic
 *
 * 用法：Litematica 加载该投影 → 原点对齐到脚下 → litematica-printer 一键打印 → 回到 DJP 播放。
 */
public final class SchematicExporter {

    /**
     * 首选排布：音符盒铺在脚底这一层（偏移 0），放不下时在脚底上方 3 格加一层（偏移 3）。
     * 偏移 0 那一层的音色方块会落在脚下一层（偏移 -1），必要时替换该层地面。
     */
    private static final int[] GROUND_STAGE_PHASE = {0, 3};
    /** 地面舞台里“音色方块可以替换地面”的音符盒层偏移 */
    private static final int GROUND_REPLACE_OFFSET = 0;
    /** 兜底排布：地面舞台放不下时的其他纵向相位（音符盒层相对脚底的 Y 偏移） */
    private static final int[][] EXTRA_LAYER_PHASES = {
            {-2, 1, 4},
            {-1, 2, 5},
    };
    /** 水平扫描半径，实际位置还会再按交互距离过滤 */
    private static final int SCAN_RADIUS = 6;

    /**
     * 玩家可以在脚下那一格里挪动，最多带来 √2 ≈ 0.707 格的距离变化。
     * 生成时按脚下那一格的中心留 0.75 格余量，保证演奏时怎么站都在交互范围内。
     */
    private static final double REACH_MARGIN = 0.75;

    /** 每条 音色方块：Block → 该音色 */
    private static final HashMap<Block, NoteBlockInstrument> BLOCK_TO_INSTRUMENT = new HashMap<>();

    static {
        for (NoteBlockInstrument inst : NoteBlockInstrument.values()) {
            Block b = Note.INSTRUMENT_BLOCKS.get(inst);
            if (b != null && b != Blocks.AIR) BLOCK_TO_INSTRUMENT.put(b, inst);
        }
    }

    private SchematicExporter() {}

    public static class Result {
        public final boolean ok;
        public final String message;
        public final Path file;

        Result(boolean ok, String message, Path file) {
            this.ok = ok;
            this.message = message;
            this.file = file;
        }
    }

    /** 主入口：导出当前选中/播放的歌曲 */
    public static Result export(Minecraft client, Song song) {
        if (client.player == null || client.level == null) {
            return new Result(false, "§c[Disc Jockey] 不在游戏里，无法生成投影", null);
        }
        if (song == null) {
            return new Result(false, "§c[Disc Jockey] 先选一首歌，再生成投影", null);
        }

        List<Note> notes = collectNotes(song);
        if (notes.isEmpty()) {
            return new Result(false, "§c[Disc Jockey] 这首歌没有音符数据", null);
        }

        LocalPlayer player = client.player;
        ClientLevel level = client.level;
        BlockPos feet = player.blockPosition();

        // 按玩家脚下那一格的中心算距离，并给“玩家在格子里挪动”留出余量。
        // 服务端/Util.canInteractWith 的判定是：AABB 距离 < 交互距离+1、方块中心距离 ≤ 6。
        Vec3 centerEye = new Vec3(feet.getX() + 0.5D, player.getEyePosition().y, feet.getZ() + 0.5D);
        double aabbReach = Math.min(player.blockInteractionRange() + 1.0D, 5.5D) - REACH_MARGIN;
        double centerReach = 6.0D - REACH_MARGIN;
        double aabbLimitSq = aabbReach * aabbReach;
        double centerLimitSq = centerReach * centerReach;

        // 重力音色方块（沙子等）的数量，用于挑选能让它们全部落在实心地面上的排布
        int gravityCount = 0;
        for (Note n : notes) if (isGravityNote(n)) gravityCount++;

        // ---------- 1. 候选位置 ----------
        // 首选地面舞台：音符盒在脚底那一层（音符盒正上方空气、正下方音色方块层可替换地面）
        PhaseLayout ground = buildLayout(level, centerEye, feet, aabbLimitSq, centerLimitSq,
                GROUND_STAGE_PHASE, GROUND_REPLACE_OFFSET);

        PhaseLayout layout;
        boolean floorOnly = false;
        if (!ground.candidates.isEmpty() && ground.baseCount >= notes.size()) {
            // 所有音符都能放在这一层地面舞台上：全部可见可点
            layout = ground;
            floorOnly = true;
        } else {
            // 地面舞台放不下（或脚下被方块挡住），再考虑其他多层相位
            layout = ground.candidates.isEmpty() ? null : ground;
            for (int[] phase : EXTRA_LAYER_PHASES) {
                PhaseLayout candidate = buildLayout(level, centerEye, feet, aabbLimitSq, centerLimitSq,
                        phase, Integer.MIN_VALUE);
                if (candidate.candidates.isEmpty()) continue;
                if (layout == null || isBetterLayout(candidate, layout, gravityCount)) layout = candidate;
            }
        }
        if (layout == null) {
            return new Result(false,
                    "§c[Disc Jockey] 附近没有空位放音符盒：请站到空旷处（周围和头顶上方需要是空气），"
                            + "或者换个平坦、地面可替换的位置再生成", null);
        }

        // ---------- 2. 分配位置 ----------
        // 单层模式只用地面的候选；否则用所选排布的全部可用位置。
        List<Candidate> pool = layout.candidates;
        if (floorOnly) {
            pool = new ArrayList<>();
            for (Candidate c : layout.candidates) {
                if (c.layerOffset == layout.baseOffset) pool.add(c);
            }
        }

        // 顺序：重力音色方块（沙子等，必须占地面层）→ 其它音色。
        List<Note> ordered = new ArrayList<>();
        for (Note n : notes) if (isGravityNote(n)) ordered.add(n);
        for (Note n : notes) if (!isGravityNote(n)) ordered.add(n);

        List<Placed> placed = new ArrayList<>();
        Set<BlockPos> used = new HashSet<>();
        int skipped = 0;

        for (Note note : ordered) {
            BlockPos chosen = null;
            if (isGravityNote(note)) {
                // 先挑地面层里有实体方块支撑的位置，再退而求其次（例如悬空生成时）
                for (Candidate c : pool) {
                    if (c.ground && c.supported && !used.contains(c.pos)) {
                        chosen = c.pos;
                        break;
                    }
                }
                if (chosen == null) {
                    for (Candidate c : pool) {
                        if (c.ground && !used.contains(c.pos)) {
                            chosen = c.pos;
                            break;
                        }
                    }
                }
            } else {
                for (Candidate c : pool) {
                    if (!used.contains(c.pos)) {
                        chosen = c.pos;
                        break;
                    }
                }
            }
            if (chosen == null) {
                skipped++;
                continue;
            }
            used.add(chosen);
            placed.add(new Placed(chosen, note));
        }

        if (placed.isEmpty()) {
            return new Result(false,
                    "§c[Disc Jockey] 附近没有空位放音符盒，请先站到空旷一点的平地上", null);
        }

        // ---------- 3. 生成 NBT ----------
        try {
            Path dir = client.gameDirectory.toPath().resolve("schematics");
            Files.createDirectories(dir);
            String safeName = song.displayName != null && !song.displayName.isBlank()
                    ? song.displayName : (song.fileName == null ? "song" : song.fileName);
            safeName = safeName.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
            if (safeName.length() > 60) safeName = safeName.substring(0, 60);
            Path out = dir.resolve("dj_" + safeName + ".litematic");

            writeLitematic(out, placed, song, feet.getX(), feet.getY(), feet.getZ());

            String stage = floorOnly
                    ? "单层地面舞台，全部可见"
                    : (layout == ground ? "地面舞台 + 空中补充层" : "多层立体舞台");
            String msg = "§a[Disc Jockey] 投影已生成：§f" + out.getFileName()
                    + " §7(" + placed.size() + " 个音符盒，" + stage
                    + (skipped > 0 ? "，§e还有 " + skipped + " 个音符放不下" : "")
                    + ") §7→ 原点对齐脚下，printer 打印";
            return new Result(true, msg, out);
        } catch (Throwable t) {
            Main.LOGGER.error("[DJP] 生成投影失败", t);
            return new Result(false, "§c[Disc Jockey] 生成投影失败：" + t.getMessage(), null);
        }
    }

    /** 内置的密堆叠音乐台模板：MI_KA_SA_ 的 Notebot 音乐台 2.0 布局（388 个音符盒） */
    private static final String DENSE_TEMPLATE_RESOURCE = "/assets/disc_jockey/dense_stage.litematic";

    /**
     * 生成内置的「密堆叠音乐台」投影。
     * 模板原点已经设在中央踏板（也就是玩家演奏时站的那一格），
     * 所以生成时玩家脚下那一格就是原点，整座舞台向下 5 格、向上 6 格展开。
     */
    public static Result exportDenseStage(Minecraft client) {
        try {
            Path dir = client.gameDirectory.toPath().resolve("schematics");
            Files.createDirectories(dir);
            Path out = dir.resolve("dj_密堆叠音乐台.litematic");
            try (InputStream in = SchematicExporter.class.getResourceAsStream(DENSE_TEMPLATE_RESOURCE)) {
                if (in == null) {
                    return new Result(false, "§c[Disc Jockey] 找不到内置的密堆叠投影模板", null);
                }
                Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
            }

            String warn = "";
            if (client.player != null && client.level != null) {
                BlockPos feet = client.player.blockPosition();
                // 最底层离原点 5 格，再下面是支撑它的地面层。
                int[][] bottomOffsets = {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {2, 0}, {-2, 0}, {0, 2}, {0, -2}};
                boolean grounded = true;
                for (int[] o : bottomOffsets) {
                    BlockPos support = feet.offset(o[0], -6, o[1]);
                    if (!client.level.getBlockState(support).isFaceSturdy(client.level, support, Direction.UP)) {
                        grounded = false;
                        break;
                    }
                }
                if (!grounded) {
                    warn = " §e注意：当前高度投影底层下面不是实心地面，建议飞到离地 5 格高处再生成";
                }
            }

            String msg = "§a[Disc Jockey] 密堆叠投影已生成：§f" + out.getFileName()
                    + " §7(388 个音符盒 · MI_KA_SA_ 的 Notebot 音乐台 2.0 布局)"
                    + " §7→ 飞到离地 5 格高处、原点对齐脚下，打印后站到中央踏板上" + warn;
            return new Result(true, msg, out);
        } catch (Throwable t) {
            Main.LOGGER.error("[DJP] 生成密堆叠投影失败", t);
            return new Result(false, "§c[Disc Jockey] 生成密堆叠投影失败：" + t.getMessage(), null);
        }
    }

    /**
     * 把歌曲里所有需要的 (音色, 音高) 去重列出来，音高按 Minecraft 音符盒范围折叠，
     * 与 Tuner 绑定 / 实际演奏使用的组合保持一致。
     */
    private static List<Note> collectNotes(Song song) {
        List<Note> result = new ArrayList<>();
        HashMap<Integer, Boolean> seen = new HashMap<>();
        int version = song.formatVersion & 0xFF;

        if (NoteClamper.hasFoldedNotes(song)) {
            for (long foldedNote : song.foldedNotes) {
                byte instrId = (byte) (foldedNote >> Note.INSTRUMENT_SHIFT);
                int nid = (int) (foldedNote >> Note.NOTE_SHIFT) & 0xFF;
                addFoldedNote(result, seen, Note.fromNbs(version, instrId & 0xFF), nid);
            }
        } else {
            // 没生成过 foldedNotes 时，按与 NoteClamper.buildFoldedNotes 相同的规则自己折叠
            for (long packedNote : song.notes) {
                byte instrId = (byte) (packedNote >> Note.INSTRUMENT_SHIFT);
                int nid = Note.extractNoteId(packedNote);
                addFoldedNote(result, seen, Note.fromNbs(version, instrId & 0xFF), nid);
            }
        }
        return result;
    }

    private static void addFoldedNote(List<Note> result, HashMap<Integer, Boolean> seen,
                                      NoteBlockInstrument instrument, int rawNote) {
        int pitch = NoteClamper.applyTranspose(rawNote, 0);
        int key = (instrument.ordinal() << 8) | (pitch & 0xFF);
        if (seen.put(key, Boolean.TRUE) != null) return;
        result.add(new Note(instrument, (byte) pitch));
    }

    /** 该音符盒的音色方块是否会掉落（沙子、沙砾、混凝土粉末、铁砧、龙蛋……） */
    private static boolean isGravityNote(Note note) {
        Block instrumentBlock = Note.INSTRUMENT_BLOCKS.get(note.instrument());
        return instrumentBlock != null && instrumentBlock instanceof FallingBlock;
    }

    /**
     * 音符盒正下方实际要放的方块。
     * 竖琴（HARP）在原版的音色方块是空气，但这里必须保证音符盒下面不是石头之类会变成别的音色的方块，
     * 所以垫一块泥土（默认音色正好也是 HARP）。
     */
    private static Block instrumentBlockFor(Note note) {
        Block b = Note.INSTRUMENT_BLOCKS.get(note.instrument());
        return (b == null || b == Blocks.AIR) ? Blocks.DIRT : b;
    }

    /**
     * 枚举一种纵向排布下的所有可用音符盒位置。
     *
     * @param aabbLimitSq 音符盒到眼部的 AABB 距离上限（平方）
     * @param centerLimitSq 音符盒中心到眼部的距离上限（平方）
     * @param replaceOffset 该层的音色方块允许替换脚下原有方块；其他层必须是空气
     */
    private static PhaseLayout buildLayout(ClientLevel level, Vec3 centerEye, BlockPos feet,
                                           double aabbLimitSq, double centerLimitSq,
                                           int[] phase, int replaceOffset) {
        List<Candidate> candidates = new ArrayList<>();
        int baseOffset = phase[0];
        int baseCount = 0;
        for (int dx = -SCAN_RADIUS; dx <= SCAN_RADIUS; dx++) {
            for (int dz = -SCAN_RADIUS; dz <= SCAN_RADIUS; dz++) {
                // 留一条 1 格宽的出口通道（+X 方向），避免打印后玩家被封在方块里
                if (dz == 0 && dx > 0) continue;
                // 玩家自己所在的整列留空，形成一个向上的开口，不把方块顶在头上
                if (dx == 0 && dz == 0) continue;
                for (int offset : phase) {
                    BlockPos pos = new BlockPos(feet.getX() + dx, feet.getY() + offset, feet.getZ() + dz);
                    if (isBlockedCell(pos, feet)) continue;
                    double distSq = new AABB(pos).distanceToSqr(centerEye);
                    if (distSq >= aabbLimitSq) continue;
                    Vec3 center = new Vec3(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D);
                    if (centerEye.distanceToSqr(center) > centerLimitSq) continue;

                    if (!level.getBlockState(pos).isAir()) continue;          // 音符盒本身
                    if (!level.getBlockState(pos.above()).isAir()) continue;  // 上方必须是空气，音符盒才会响

                    BlockPos instrPos = pos.below();
                    BlockState instrState = level.getBlockState(instrPos);
                    boolean instrOk;
                    if (instrState.isAir()) {
                        instrOk = true;
                    } else if (offset == replaceOffset) {
                        // 地面舞台会替换脚下那一层地面；破坏不了的方块（基岩等）不碰
                        instrOk = instrState.getDestroySpeed(level, instrPos) >= 0f;
                    } else {
                        instrOk = false;
                    }
                    if (!instrOk) continue;

                    candidates.add(new Candidate(pos, distSq, offset));
                    if (offset == baseOffset) baseCount++;
                }
            }
        }
        if (candidates.isEmpty()) {
            return new PhaseLayout(candidates, Integer.MAX_VALUE, 0, baseOffset, 0);
        }

        // 地面层 = 该排布里可用的最低音色方块层
        int groundY = Integer.MAX_VALUE;
        for (Candidate c : candidates) groundY = Math.min(groundY, c.pos.below().getY());

        int supportedGroundCount = 0;
        for (Candidate c : candidates) {
            if (c.pos.below().getY() != groundY) continue;
            c.ground = true;
            BlockPos supportPos = c.pos.below(2);
            // 音色方块下面有实心方块支撑，重力方块放上去才不会掉
            if (level.getBlockState(supportPos).isFaceSturdy(level, supportPos, Direction.UP)) {
                c.supported = true;
                supportedGroundCount++;
            }
        }
        candidates.sort(Comparator.comparingDouble(c -> c.distSq));
        return new PhaseLayout(candidates, groundY, supportedGroundCount, baseOffset, baseCount);
    }

    /** 选排布：优先保证重力方块能全部落在地面层有支撑的位置，其次选空位更多的 */
    private static boolean isBetterLayout(PhaseLayout a, PhaseLayout b, int gravityCount) {
        if (gravityCount > 0) {
            boolean aEnough = a.supportedGroundCount >= gravityCount;
            boolean bEnough = b.supportedGroundCount >= gravityCount;
            if (aEnough != bEnough) return aEnough;
            if (!aEnough && a.supportedGroundCount != b.supportedGroundCount) {
                return a.supportedGroundCount > b.supportedGroundCount;
            }
        }
        return a.candidates.size() > b.candidates.size();
    }

    /** 玩家身体两格、以及“身体格正下方”都不能放音符盒（音色方块会卡在身体/脚下） */
    private static boolean isBlockedCell(BlockPos pos, BlockPos feet) {
        return pos.equals(feet) || pos.equals(feet.above())
                || pos.below().equals(feet) || pos.below().equals(feet.above());
    }

    private static final class PhaseLayout {
        final List<Candidate> candidates;
        final int groundY;
        final int supportedGroundCount;
        final int baseOffset;
        final int baseCount;

        PhaseLayout(List<Candidate> candidates, int groundY, int supportedGroundCount,
                    int baseOffset, int baseCount) {
            this.candidates = candidates;
            this.groundY = groundY;
            this.supportedGroundCount = supportedGroundCount;
            this.baseOffset = baseOffset;
            this.baseCount = baseCount;
        }
    }

    private static final class Candidate {
        final BlockPos pos;
        final double distSq;
        final int layerOffset;
        boolean ground;
        boolean supported;

        Candidate(BlockPos pos, double distSq, int layerOffset) {
            this.pos = pos;
            this.distSq = distSq;
            this.layerOffset = layerOffset;
        }
    }

    private static final class Placed {
        final BlockPos pos;
        final Note note;

        Placed(BlockPos pos, Note note) {
            this.pos = pos;
            this.note = note;
        }
    }

    // ==================== .litematic 写出 ====================

    private static void writeLitematic(Path file, List<Placed> placed, Song song,
                                       int feetX, int feetY, int feetZ) throws Exception {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

        // 收集所有要放的方块：音符盒 + 其下方的音色方块（竖琴垫泥土）
        List<Cell> cells = new ArrayList<>();
        for (Placed p : placed) {
            cells.add(new Cell(p.pos, noteBlockState(p.note)));
            cells.add(new Cell(p.pos.below(), instrumentBlockFor(p.note).defaultBlockState()));
        }
        for (Cell c : cells) {
            minX = Math.min(minX, c.pos.getX()); maxX = Math.max(maxX, c.pos.getX());
            minY = Math.min(minY, c.pos.getY()); maxY = Math.max(maxY, c.pos.getY());
            minZ = Math.min(minZ, c.pos.getZ()); maxZ = Math.max(maxZ, c.pos.getZ());
        }
        int sx = maxX - minX + 1, sy = maxY - minY + 1, sz = maxZ - minZ + 1;
        int volume = sx * sy * sz;

        // 调色板：air + 用到的各种方块状态
        List<BlockState> palette = new ArrayList<>();
        palette.add(Blocks.AIR.defaultBlockState());
        HashMap<BlockState, Integer> indexOf = new HashMap<>();
        indexOf.put(Blocks.AIR.defaultBlockState(), 0);
        int[] grid = new int[volume];
        java.util.Arrays.fill(grid, 0);

        int totalBlocks = 0;
        for (Cell c : cells) {
            Integer idx = indexOf.get(c.state);
            if (idx == null) {
                idx = palette.size();
                palette.add(c.state);
                indexOf.put(c.state, idx);
            }
            int lx = c.pos.getX() - minX, ly = c.pos.getY() - minY, lz = c.pos.getZ() - minZ;
            grid[ly * (sx * sz) + lz * sx + lx] = idx;
            totalBlocks++;
        }

        int bits = Math.max(2, Integer.SIZE - Integer.numberOfLeadingZeros(palette.size() - 1));
        long[] states = new long[(int) (((long) volume * bits + 63) / 64)];
        for (int i = 0; i < volume; i++) setAt(states, bits, i, grid[i]);

        CompoundTag root = new CompoundTag();
        root.putInt("MinecraftDataVersion", net.minecraft.SharedConstants.getCurrentVersion().dataVersion().version());
        root.putInt("Version", 7);
        root.putInt("SubVersion", 1);

        CompoundTag meta = new CompoundTag();
        meta.putString("Name", "DJ: " + (song.displayName == null ? "song" : song.displayName));
        meta.putString("Author", "Disc Jockey Plus");
        meta.putString("Description",
                "由 Disc Jockey Plus 生成：音符盒舞台。优先在脚底铺成单层地面舞台（全部可见），"
                        + "放不下时才向空中加补充层；每个音符盒正下方放好对应音色方块，"
                        + "沙子等重力类音色方块全部放在最底层（地面层）。");
        meta.putInt("RegionCount", 1);
        meta.putInt("TotalVolume", volume);
        meta.putInt("TotalBlocks", totalBlocks);
        meta.putLong("TimeCreated", System.currentTimeMillis());
        meta.putLong("TimeModified", System.currentTimeMillis());
        CompoundTag enclosing = new CompoundTag();
        enclosing.putInt("x", sx);
        enclosing.putInt("y", sy);
        enclosing.putInt("z", sz);
        meta.put("EnclosingSize", enclosing);
        meta.putIntArray("PreviewImageData", new int[0]);
        root.put("Metadata", meta);

        ListTag paletteTag = new ListTag();
        for (BlockState state : palette) paletteTag.addTag(paletteTag.size(), NbtUtils.writeBlockState(state));

        CompoundTag region = new CompoundTag();
        region.put("BlockStatePalette", paletteTag);
        region.putLongArray("BlockStates", states);
        region.put("TileEntities", new ListTag());
        region.put("Entities", new ListTag());
        region.put("PendingBlockTicks", new ListTag());
        region.put("PendingFluidTicks", new ListTag());
        CompoundTag pos = new CompoundTag();
        // 原点 = 生成时玩家脚下的那格，方便在 Litematica 里对齐（把橙色角块放到脚下）
        pos.putInt("x", minX - feetX);
        pos.putInt("y", minY - feetY);
        pos.putInt("z", minZ - feetZ);
        CompoundTag size = new CompoundTag();
        size.putInt("x", sx);
        size.putInt("y", sy);
        size.putInt("z", sz);
        region.put("Position", pos);
        region.put("Size", size);

        CompoundTag regions = new CompoundTag();
        regions.put("Main", region);
        root.put("Regions", regions);

        NbtIo.writeCompressed(root, file);
    }

    /**
     * 直接写出音符盒的 INSTRUMENT 与 NOTE：
     * 打印器会按投影里的方块状态放置，不能指望服务器邻居更新来重算音色。
     */
    private static BlockState noteBlockState(Note note) {
        int pitch = NoteClamper.applyTranspose(note.note(), 0);
        return Blocks.NOTE_BLOCK.defaultBlockState()
                .setValue(BlockStateProperties.NOTE, pitch)
                .setValue(BlockStateProperties.NOTEBLOCK_INSTRUMENT, note.instrument());
    }

    private static void setAt(long[] arr, int bits, long index, int value) {
        long mask = (1L << bits) - 1L;
        long offset = index * bits;
        int startIndex = (int) (offset >> 6);
        int endIndex = (int) (((index + 1) * (long) bits - 1) >> 6);
        int startBit = (int) (offset & 0x3F);
        arr[startIndex] = arr[startIndex] & ~(mask << startBit) | ((long) value & mask) << startBit;
        if (startIndex != endIndex) {
            int endOffset = 64 - startBit;
            int j = bits - endOffset;
            arr[endIndex] = arr[endIndex] >>> j << j | ((long) value & mask) >> endOffset;
        }
    }

    private static final class Cell {
        final BlockPos pos;
        final BlockState state;

        Cell(BlockPos pos, BlockState state) {
            this.pos = pos;
            this.state = state;
        }
    }
}
