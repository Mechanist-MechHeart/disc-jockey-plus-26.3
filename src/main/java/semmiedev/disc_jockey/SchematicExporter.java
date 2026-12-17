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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 按当前歌曲生成 Litematica 投影（.litematic）：
 *  - 找出歌曲需要的全部 (音色, 音高) 组合
 *  - 在玩家伸手可及的范围内把音符盒排成「多层立体舞台」：
 *      每层都是音符盒在上、对应音色方块紧贴正下方；
 *      音符盒正上方必须留空（原版规则：只有上方是空气，音符盒才会响），
 *      所以相邻层高差 3 格（音色方块 / 音符盒 / 空气）；
 *      底层（地面层）贴着地面，往上逐层叠进空中，位置按离玩家由近到远分配
 *  - 会掉落的音色方块（沙子等重力方块）只放在最底层，避免打印时悬空掉下来
 *  - 玩家身体所在的柱子和一条 1 格宽的出口通道留空，避免打印后被方块封住
 *  - 输出到 .minecraft/schematics/dj_<歌名>.litematic
 *
 * 用法：Litematica 加载该投影 → 放置到脚下（底层贴地）→ litematica-printer 一键打印 → 回到 DJP 播放。
 */
public final class SchematicExporter {

    /**
     * 三种可选的纵向排布（音符盒层相对玩家脚底的 Y 偏移）。
     * 同一列里相邻层相差 3：音色方块在音符盒正下方，音符盒正上方留一格空气。
     * 三种相位分别让底层音色方块落在脚底、脚底下 1 格、脚底下 2 格处，
     * 生成时会自动挑选与当前地面/空位最匹配、能放最多音符盒的一种。
     */
    private static final int[][] NOTE_LAYER_PHASES = {
            {-2, 1, 4},
            {-3, 0, 3},
            {-1, 2, 5},
    };
    /** 水平扫描半径，实际位置还会再按手长过滤 */
    private static final int SCAN_RADIUS = 6;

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
        Vec3 eye = player.getEyePosition();
        BlockPos feet = player.blockPosition();

        // 原版手长（客户端交互距离），留一点余量防止边缘点不到
        double reach = Math.min(player.blockInteractionRange(), 4.5D) - 0.15D;
        double reachSq = reach * reach;

        // 重力音色方块（沙子等）的数量，用于挑选能让它们全部落在实心地面上的排布
        int gravityCount = 0;
        for (Note n : notes) if (isGravityNote(n)) gravityCount++;

        // ---------- 1. 候选位置：挑一种能放最多音符盒的纵向排布（相位） ----------
        // 每个候选点需要：在交互距离内、音符盒格/音色方块格/音符盒上方一格都是空气、不压到玩家身体。
        PhaseLayout layout = null;
        for (int[] phase : NOTE_LAYER_PHASES) {
            PhaseLayout candidate = buildLayout(level, eye, feet, reachSq, phase);
            if (candidate.candidates.isEmpty()) continue;
            if (layout == null || isBetterLayout(candidate, layout, gravityCount)) layout = candidate;
        }
        if (layout == null) {
            return new Result(false,
                    "§c[Disc Jockey] 附近没有空位放音符盒：请站到空旷处（周围和头顶上方需要是空气），"
                            + "或先把脚下挖掉几层再生成", null);
        }

        // ---------- 2. 分配位置 ----------
        // 候选位置之间天然不会重叠（同一列相邻层差 3 格），所以只需要保证一个位置不被重复使用。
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
                for (Candidate c : layout.candidates) {
                    if (c.ground && c.supported && !used.contains(c.pos)) {
                        chosen = c.pos;
                        break;
                    }
                }
                if (chosen == null) {
                    for (Candidate c : layout.candidates) {
                        if (c.ground && !used.contains(c.pos)) {
                            chosen = c.pos;
                            break;
                        }
                    }
                }
            } else {
                for (Candidate c : layout.candidates) {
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

            String msg = "§a[Disc Jockey] 投影已生成：§f" + out.getFileName()
                    + " §7(" + placed.size() + " 个音符盒，多层立体舞台"
                    + (skipped > 0 ? "，§e还有 " + skipped + " 个音符放不下" : "")
                    + ") §7→ Litematica 加载后把底层对齐地面，再用 printer 打印";
            return new Result(true, msg, out);
        } catch (Throwable t) {
            Main.LOGGER.error("[DJP] 生成投影失败", t);
            return new Result(false, "§c[Disc Jockey] 生成投影失败：" + t.getMessage(), null);
        }
    }

    /** 把歌曲里所有需要的 (音色,音高) 去重列出来（与 Tuner 绑定逻辑一致） */
    private static List<Note> collectNotes(Song song) {
        List<Note> result = new ArrayList<>();
        if (NoteClamper.hasFoldedNotes(song)) {
            HashMap<Long, Boolean> seen = new HashMap<>();
            int version = song.formatVersion & 0xFF;
            for (long foldedNote : song.foldedNotes) {
                byte instrId = (byte) (foldedNote >> Note.INSTRUMENT_SHIFT);
                byte nid = (byte) ((foldedNote >> Note.NOTE_SHIFT) & 0xFF);
                long key = ((long) (instrId & 0xFF) << 8) | (nid & 0xFF);
                if (seen.containsKey(key)) continue;
                seen.put(key, true);
                result.add(new Note(Note.fromNbs(version, instrId & 0xFF), nid));
            }
            return result;
        }
        result.addAll(song.uniqueNotes);
        return result;
    }

    /** 该音符盒的音色方块是否会掉落（沙子、沙砾、混凝土粉末、铁砧、龙蛋……） */
    private static boolean isGravityNote(Note note) {
        Block instrumentBlock = Note.INSTRUMENT_BLOCKS.get(note.instrument());
        return instrumentBlock != null && instrumentBlock instanceof FallingBlock;
    }

    /**
     * 枚举一种纵向排布（相位）下所有可用的音符盒位置。
     * 候选点互相独立：同一列相邻层差 3 格，占用的方块/留空不会重叠。
     */
    private static PhaseLayout buildLayout(ClientLevel level, Vec3 eye, BlockPos feet,
                                           double reachSq, int[] phase) {
        List<Candidate> candidates = new ArrayList<>();
        for (int dx = -SCAN_RADIUS; dx <= SCAN_RADIUS; dx++) {
            for (int dz = -SCAN_RADIUS; dz <= SCAN_RADIUS; dz++) {
                // 留一条 1 格宽的出口通道（+X 方向），避免打印后玩家被封在方块里
                if (dz == 0 && dx > 0) continue;
                for (int offset : phase) {
                    BlockPos pos = new BlockPos(feet.getX() + dx, feet.getY() + offset, feet.getZ() + dz);
                    if (isBlockedCell(pos, feet)) continue;
                    double distSq = new AABB(pos).distanceToSqr(eye);
                    if (distSq >= reachSq) continue;
                    if (!level.getBlockState(pos).isAir()) continue;            // 音符盒本身
                    if (!level.getBlockState(pos.below()).isAir()) continue;    // 正下方放音色方块
                    if (!level.getBlockState(pos.above()).isAir()) continue;    // 上方必须是空气，音符盒才会响
                    candidates.add(new Candidate(pos, distSq));
                }
            }
        }
        if (candidates.isEmpty()) return new PhaseLayout(candidates, Integer.MAX_VALUE, 0);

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
        return new PhaseLayout(candidates, groundY, supportedGroundCount);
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

        PhaseLayout(List<Candidate> candidates, int groundY, int supportedGroundCount) {
            this.candidates = candidates;
            this.groundY = groundY;
            this.supportedGroundCount = supportedGroundCount;
        }
    }

    private static final class Candidate {
        final BlockPos pos;
        final double distSq;
        boolean ground;
        boolean supported;

        Candidate(BlockPos pos, double distSq) {
            this.pos = pos;
            this.distSq = distSq;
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

        // 收集所有要放的方块：音符盒 + 其下方的音色方块
        List<Cell> cells = new ArrayList<>();
        for (Placed p : placed) {
            cells.add(new Cell(p.pos, noteBlockState(p.note.note())));
            Block instrumentBlock = Note.INSTRUMENT_BLOCKS.get(p.note.instrument());
            if (instrumentBlock != null && instrumentBlock != Blocks.AIR) {
                cells.add(new Cell(p.pos.below(), instrumentBlock.defaultBlockState()));
            }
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
                "由 Disc Jockey Plus 生成：多层音符盒舞台。音符盒逐层向空中叠放，"
                        + "每个音符盒正下方放好对应音色方块；沙子等重力类音色方块全部放在最底层（地面层）。"
                        + "站在舞台中间演奏即可。");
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

    private static BlockState noteBlockState(byte note) {
        return Blocks.NOTE_BLOCK.defaultBlockState()
                .setValue(BlockStateProperties.NOTE, (int) (note & 0x7F) % 25);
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
