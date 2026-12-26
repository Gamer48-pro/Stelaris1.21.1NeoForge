package net.livingseasons;

import java.util.LinkedHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** Brings chunks up to date with the calendar when they load and once per day. */
public class ChunkCatchUp {
    private final LinkedHashSet<Long> loaded = new LinkedHashSet<>();
    private final LinkedHashSet<Long> queue = new LinkedHashSet<>();
    private long lastDay = -1;

    private static boolean overworld(ChunkEvent event) {
        return event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD;
    }

    @SubscribeEvent
    public void load(ChunkEvent.Load event) {
        if (!overworld(event)) return;
        long key = event.getChunk().getPos().toLong();
        loaded.add(key);
        queue.add(key);
    }

    @SubscribeEvent
    public void unload(ChunkEvent.Unload event) {
        if (!overworld(event)) return;
        long key = event.getChunk().getPos().toLong();
        loaded.remove(key);
        queue.remove(key);
    }

    @SubscribeEvent
    public void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return;
        long day = level.getDayTime() / 24000;
        if (day != lastDay) {
            lastDay = day;
            queue.addAll(loaded);
        }
        // a few chunks per tick to avoid lag
        int done = 0;
        for (int i = 0; i < 16 && done < 2 && !queue.isEmpty(); i++) {
            long key = queue.iterator().next();
            queue.remove(key);
            ChunkPos chunk = new ChunkPos(key);
            // near players the weather does the work, so nothing pops in
            if (level.players().stream().anyMatch(p -> p.chunkPosition().getChessboardDistance(chunk) <= 8)) {
                continue;
            }
            BlockPos min = new BlockPos(chunk.getMinBlockX() - 1, 64, chunk.getMinBlockZ() - 1);
            if (!level.hasChunksAt(min, min.offset(17, 0, 17))) {
                queue.add(key);
                continue;
            }
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    update(level, new BlockPos(chunk.getMinBlockX() + x, 0, chunk.getMinBlockZ() + z), day);
                }
            }
            done++;
        }
    }

    private static void set(ServerLevel level, BlockPos pos, BlockState state) {
        level.setBlock(pos, state, Block.UPDATE_CLIENTS);
    }

    private static void update(ServerLevel level, BlockPos column, long day) {
        int season = LivingSeasons.season(day);
        BlockPos pos = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
        if (level.getBlockState(pos.below()).getBlock() instanceof SnowLayerBlock) pos = pos.below();
        BlockState state = level.getBlockState(pos);
        BlockState below = level.getBlockState(pos.below());
        Biome biome = level.getBiome(pos).value();

        if (season >= 2 && state.isAir() && below.isSolid() && below.is(BlockTags.DIRT) && season == 2) {
            // some leaf piles under trees
            BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, column);
            if (level.getBlockState(top.below()).is(BlockTags.LEAVES) && level.getRandom().nextInt(6) == 0) {
                set(level, pos, LivingSeasons.LEAF_PILE.get().defaultBlockState());
            }
        } else if (season < 2 && state.is(LivingSeasons.LEAF_PILE.get())) {
            set(level, pos, Blocks.AIR.defaultBlockState());
        }

        if (season == 3) {
            if (!biome.hasPrecipitation()) return;
            int winterDay = (int) (day % LivingSeasons.SEASON_DAYS);
            if (below.is(Blocks.WATER) && below.getFluidState().isSource()) {
                if (winterDay >= 2) set(level, pos.below(), Blocks.ICE.defaultBlockState());
                return;
            }
            if (level.getBrightness(LightLayer.BLOCK, pos) > 9 || below.is(BlockTags.STAIRS)) return;
            if (winterDay < 2) return;
            int target = Math.min(4, winterDay - 1);
            boolean canAdd = state.isAir() && Blocks.SNOW.defaultBlockState().canSurvive(level, pos);
            boolean lower = state.is(Blocks.SNOW) && state.getValue(SnowLayerBlock.LAYERS) < target;
            if (canAdd || lower) {
                set(level, pos, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, target));
            }
        } else if (!biome.coldEnoughToSnow(pos) && (season != 0 || day % LivingSeasons.SEASON_DAYS >= 3)) {
            if (state.is(Blocks.SNOW)) set(level, pos, Blocks.AIR.defaultBlockState());
            Drifts drifts = Drifts.get(level);
            for (BlockPos p = pos.below(); drifts.has(level, p); p = p.below()) {
                drifts.remove(p);
                set(level, p, Blocks.AIR.defaultBlockState());
            }
            if (below.is(Blocks.ICE) && level.getBlockState(pos.below(2)).is(Blocks.WATER)) set(level, pos.below(), Blocks.WATER.defaultBlockState());
        }
    }
}
