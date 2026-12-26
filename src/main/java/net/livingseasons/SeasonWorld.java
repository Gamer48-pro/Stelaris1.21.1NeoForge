package net.livingseasons;

import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.block.CropGrowEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

public class SeasonWorld {
    private long lastDay = -1;
    private final LinkedHashSet<BlockPos> fires = new LinkedHashSet<>();
    private final ArrayDeque<BlockPos> burned = new ArrayDeque<>();

    private static Direction wind(long day) {
        return Direction.from2DDataValue(Math.floorMod(Long.hashCode(day * 341873128712L) >> 3, 4));
    }

    private static int season(Level level) {
        return LivingSeasons.season(level.getDayTime() / 24000);
    }

    /** Top of a column; snow and leaf piles count as the top block itself. */
    private static BlockPos surface(ServerLevel level, BlockPos column) {
        BlockPos pos = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, column);
        BlockState below = level.getBlockState(pos.below());
        boolean pile = below.getBlock() instanceof SnowLayerBlock;
        return pile ? pos.below() : pos;
    }

    private static int layers(BlockState state) {
        return state.getBlock() instanceof SnowLayerBlock ? state.getValue(SnowLayerBlock.LAYERS) : 0;
    }

    private static void removeLayer(ServerLevel level, BlockPos pos, BlockState state) {
        int n = layers(state);
        level.setBlockAndUpdate(pos, n > 1 ? state.setValue(SnowLayerBlock.LAYERS, n - 1)
                : Blocks.AIR.defaultBlockState());
    }

    private static void addLayer(ServerLevel level, BlockPos pos, BlockState pile) {
        BlockState state = level.getBlockState(pos);
        if (state.is(pile.getBlock())) {
            int n = layers(state);
            if (n < 8) level.setBlockAndUpdate(pos, state.setValue(SnowLayerBlock.LAYERS, n + 1));
        } else if (state.isAir() && pile.canSurvive(level, pos)) {
            level.setBlockAndUpdate(pos, pile);
        }
    }

    @SubscribeEvent
    public void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            PacketDistributor.sendToPlayer(player, new LivingSeasons.SeasonPayload(
                    (int) (player.server.overworld().getDayTime() / 24000)));
        }
    }

    @SubscribeEvent
    public void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return;
        long day = level.getDayTime() / 24000;
        LivingSeasons.clientDay = (int) day;
        if (day != lastDay) {
            if (lastDay >= 0 && LivingSeasons.season(day) != 1
                    && LivingSeasons.season(day) != LivingSeasons.season(lastDay)) {
                level.setWeatherParameters(0, 12000, true, false);
            }
            lastDay = day;
            PacketDistributor.sendToAllPlayers(new LivingSeasons.SeasonPayload((int) day));
        }
        int season = LivingSeasons.season(day);
        Direction wind = wind(day);
        RandomSource random = level.getRandom();
        for (ServerPlayer player : level.players()) {
            for (int i = 0; i < 32; i++) {
                BlockPos column = player.blockPosition()
                        .offset(random.nextInt(129) - 64, 0, random.nextInt(129) - 64);
                // neighbours must be loaded too
                if (!level.hasChunksAt(column.offset(-2, 0, -2), column.offset(2, 0, 2))) continue;
                update(level, surface(level, column), season, wind, random);
            }
            if (season == 1 && day % LivingSeasons.SEASON_DAYS >= 4 && !level.isRaining() && random.nextInt(2400) == 0) {
                lightning(level, player.blockPosition()
                        .offset(random.nextInt(97) - 48, 0, random.nextInt(97) - 48));
            }
        }
        if (level.getGameTime() % 40 == 0) spreadFire(level, wind, random);
        if (level.getGameTime() % 200 == 0) regrow(level, random);
    }

    private void update(ServerLevel level, BlockPos pos, int season, Direction wind, RandomSource random) {
        BlockState state = level.getBlockState(pos);
        BlockState below = level.getBlockState(pos.below());
        Biome biome = level.getBiome(pos).value();
        boolean warmed = level.getBrightness(LightLayer.BLOCK, pos) > 9;

        if (state.is(LivingSeasons.LEAF_PILE.get())) {
            if (season < 2 && random.nextInt(18) == 0) {
                removeLayer(level, pos, state);
            } else if (season >= 2) {
                // wind moves loose leaves until they meet a wall
                BlockPos next = pos.relative(wind);
                if (random.nextInt(4) == 0 && level.getBlockState(next).isAir()
                        && state.getBlock().defaultBlockState().canSurvive(level, next)) {
                    removeLayer(level, pos, state);
                    addLayer(level, next, LivingSeasons.LEAF_PILE.get().defaultBlockState());
                }
            }
        } else if (season == 2 && random.nextInt(4) < level.getDayTime() / 24000 % LivingSeasons.SEASON_DAYS) {
            dropLeaves(level, pos, random);
        }

        if (season == 3) {
            if (below.is(Blocks.WATER) && below.getFluidState().isSource() && biome.hasPrecipitation()) {
                // lakes freeze from the shore inwards
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    BlockState side = level.getBlockState(pos.below().relative(d));
                    if ((side.is(Blocks.ICE) || side.isSolid()) && random.nextInt(10) == 0) {
                        level.setBlockAndUpdate(pos.below(), Blocks.ICE.defaultBlockState());
                        break;
                    }
                }
            } else if (state.is(Blocks.SNOW) && warmed) {
                removeLayer(level, pos, state);
            } else if (level.getRainLevel(1F) > 0.9F && biome.hasPrecipitation() && !warmed
                    && random.nextInt(10) == 0) {
                snow(level, pos, wind);
            }
            // snow only slides during heavy weather, and only from deep piles
            BlockPos top = surface(level, pos);
            if (level.isThundering() && layers(level.getBlockState(top)) >= 6 && random.nextInt(10) == 0) {
                slide(level, top);
            }
            return;
        }

        boolean thaw = !biome.coldEnoughToSnow(pos);
        // each column is visited about every 500 ticks: a deep cover lasts 2-4 days
        if (!thaw || random.nextInt(18) != 0) return;
        // spring sun melts open places first
        boolean sunny = level.isDay() && !level.isRaining();
        if (state.is(Blocks.SNOW) && (sunny || random.nextInt(2) == 0)) {
            removeLayer(level, pos, state);
            if (layers(state) == 1 && random.nextInt(6) == 0
                    && Blocks.SHORT_GRASS.defaultBlockState().canSurvive(level, pos)) {
                level.setBlockAndUpdate(pos, Blocks.SHORT_GRASS.defaultBlockState());
            }
            if (season == 0 && random.nextInt(60) == 0 && hollow(level, pos)) {
                level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState());
            }
        } else if (Drifts.get(level).has(level, pos.below())) {
            Drifts.get(level).remove(pos.below());
            level.setBlockAndUpdate(pos.below(), Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 8));
        } else if (below.is(Blocks.ICE) && level.getBlockState(pos.below(2)).is(Blocks.WATER)) {
            level.setBlockAndUpdate(pos.below(), Blocks.WATER.defaultBlockState());
        } else if (season == 1 && level.getDayTime() / 24000 % LivingSeasons.SEASON_DAYS >= 4 && below.is(Blocks.WATER) && below.getFluidState().isSource()
                && level.getBlockState(pos.below(2)).isSolid() && solidSides(level, pos.below()) >= 2
                && random.nextInt(8) == 0) {
            level.setBlockAndUpdate(pos.below(), Blocks.AIR.defaultBlockState());
        }
    }

    private static int solidSides(ServerLevel level, BlockPos pos) {
        int n = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (level.getBlockState(pos.relative(d)).isSolid()) n++;
        }
        return n;
    }

    private static boolean hollow(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos.below()).is(BlockTags.DIRT) && solidSides(level, pos) == 4;
    }

    private void dropLeaves(ServerLevel level, BlockPos top, RandomSource random) {
        if (random.nextInt(3) != 0 || !level.getBlockState(top.below()).is(BlockTags.LEAVES)) return;
        BlockPos pos = top.below();
        for (int i = 0; i < 24 && level.getBlockState(pos).is(BlockTags.LEAVES); i++) pos = pos.below();
        for (int i = 0; i < 24 && level.getBlockState(pos.below()).isAir(); i++) pos = pos.below();
        addLayer(level, pos, LivingSeasons.LEAF_PILE.get().defaultBlockState());
    }

    private void snow(ServerLevel level, BlockPos pos, Direction wind) {
        // snow falls through trees to the ground
        BlockPos ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos);
        if (level.getBlockState(ground.below()).getBlock() instanceof SnowLayerBlock) ground = ground.below();
        BlockState below = level.getBlockState(ground.below());
        BlockState state = level.getBlockState(ground);
        if (state.is(Blocks.SHORT_GRASS) || state.is(Blocks.FERN) || state.is(Blocks.TALL_GRASS)
                || state.is(Blocks.LARGE_FERN)) {
            BlockPos base = state.is(Blocks.TALL_GRASS) || state.is(Blocks.LARGE_FERN)
                    ? (level.getBlockState(ground.below()).is(state.getBlock()) ? ground.below() : ground) : ground;
            level.setBlockAndUpdate(base, Blocks.SNOW.defaultBlockState());
            return;
        }
        // steep roofs shed their snow
        if (below.is(BlockTags.STAIRS)) return;

        // lee side of a wall collects deep drifts, the windward side stays thin
        boolean lee = level.getBlockState(ground.relative(wind.getOpposite())).isSolid();
        boolean windward = level.getBlockState(ground.relative(wind)).isSolid();
        if (windward && layers(state) >= 2) return;
        addLayer(level, ground, Blocks.SNOW.defaultBlockState());
        if (lee) addLayer(level, ground, Blocks.SNOW.defaultBlockState());

        state = level.getBlockState(ground);
        if (!state.is(Blocks.SNOW) || layers(state) < 8) return;
        boolean roof = (below.is(BlockTags.PLANKS) || below.is(BlockTags.WOODEN_SLABS))
                && level.getBlockState(ground.below(2)).isAir() && flat(level, ground.below());
        if (roof && level.getRandom().nextInt(10) == 0) {
            level.destroyBlock(ground.below(), true);
            level.setBlockAndUpdate(ground, Blocks.AIR.defaultBlockState());
        } else if (lee) {
            Drifts drifts = Drifts.get(level);
            int depth = 0;
            while (depth < 3 && drifts.has(level, ground.below(depth + 1))) depth++;
            if (depth < 3) {
                level.setBlockAndUpdate(ground, Blocks.SNOW_BLOCK.defaultBlockState());
                drifts.add(ground);
            }
        }
    }

    private static boolean flat(ServerLevel level, BlockPos center) {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                BlockState s = level.getBlockState(center.offset(x, 0, z));
                if (!s.is(BlockTags.PLANKS) && !s.is(BlockTags.WOODEN_SLABS)) return false;
            }
        }
        return true;
    }

    /** Moves one layer downhill if a pile is more than 2 layers taller than its neighbour. */
    private BlockPos slide(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!state.is(Blocks.SNOW) || layers(state) < 3) return null;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos next = pos.relative(d);
            if (!level.hasChunkAt(next) || !level.getBlockState(next).isAir()) continue;
            // fall to the ground; logs and other blocks stop the slide
            for (int i = 0; i < 8 && level.getBlockState(next.below()).isAir(); i++) next = next.below();
            BlockState under = level.getBlockState(next.below());
            if (under.is(Blocks.SNOW) && layers(under) < 8) next = next.below();
            if (next.getY() >= pos.getY()) continue;
            removeLayer(level, pos, state);
            addLayer(level, next, Blocks.SNOW.defaultBlockState());
            return next;
        }
        return null;
    }

    @SubscribeEvent
    public void snowball(ProjectileImpactEvent event) {
        if (!(event.getProjectile() instanceof Snowball ball) || !(ball.level() instanceof ServerLevel level)
                || level.dimension() != Level.OVERWORLD
                || !(event.getRayTraceResult() instanceof BlockHitResult hit)) return;
        ArrayDeque<BlockPos> wave = new ArrayDeque<>();
        wave.add(surface(level, hit.getBlockPos()));
        for (int steps = 0; !wave.isEmpty() && steps < 200; steps++) {
            BlockPos pos = wave.poll();
            if (!level.hasChunksAt(pos.offset(-2, 0, -2), pos.offset(2, 0, 2))) continue;
            BlockPos moved = slide(level, pos);
            if (moved == null) continue;
            wave.add(moved);
            wave.add(pos);
            for (Direction d : Direction.Plane.HORIZONTAL) wave.add(surface(level, pos.relative(d)));
        }
    }

    private void lightning(ServerLevel level, BlockPos column) {
        if (!level.hasChunkAt(column)) return;
        BlockPos pos = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, column);
        if (level.getBiome(pos).value().coldEnoughToSnow(pos)) return;
        var bolt = EntityType.LIGHTNING_BOLT.create(level);
        if (bolt == null) return;
        bolt.moveTo(Vec3.atBottomCenterOf(pos));
        level.addFreshEntity(bolt);
        if (level.getBlockState(pos).isAir()) {
            level.setBlockAndUpdate(pos, BaseFireBlock.getState(level, pos));
            fires.add(pos);
        }
    }

    private void spreadFire(ServerLevel level, Direction wind, RandomSource random) {
        var current = new java.util.ArrayList<>(fires);
        for (BlockPos pos : current) {
            fires.remove(pos);
            if (!level.hasChunksAt(pos.offset(-2, 0, -2), pos.offset(2, 0, 2))) continue;
            if (level.getBlockState(pos.below()).is(Blocks.GRASS_BLOCK)) {
                level.setBlockAndUpdate(pos.below(), Blocks.COARSE_DIRT.defaultBlockState());
                if (burned.size() < 2000) burned.add(pos.below());
            }
            BlockPos next = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,
                    pos.relative(random.nextInt(4) == 0 ? wind.getClockWise() : wind));
            BlockState ground = level.getBlockState(next.below());
            // water and bare ground stop the fire
            boolean fuel = ground.is(Blocks.GRASS_BLOCK) || ground.is(BlockTags.LEAVES) || ground.is(BlockTags.LOGS);
            if (fuel && level.getBlockState(next).canBeReplaced() && fires.size() < 120 && !level.isRaining()) {
                level.setBlockAndUpdate(next, BaseFireBlock.getState(level, next));
                fires.add(next);
            }
        }
    }

    private void regrow(ServerLevel level, RandomSource random) {
        BlockPos pos = burned.poll();
        if (pos == null || !level.hasChunkAt(pos) || season(level) == 3) return;
        if (!level.getBlockState(pos).is(Blocks.COARSE_DIRT)) return;
        level.setBlockAndUpdate(pos, Blocks.GRASS_BLOCK.defaultBlockState());
        if (random.nextInt(8) == 0 && level.getBlockState(pos.above()).isAir()) {
            level.setBlockAndUpdate(pos.above(), Blocks.OAK_SAPLING.defaultBlockState());
        }
    }

    @SubscribeEvent
    public void placed(BlockEvent.EntityPlaceEvent event) {
        // a block placed by someone is no longer a drift
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD) {
            Drifts.get(level).remove(event.getPos());
        }
    }

    @SubscribeEvent
    public void crops(CropGrowEvent.Pre event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD
                && season(level) == 3 && level.canSeeSky(event.getPos().above())) {
            event.setResult(CropGrowEvent.Pre.Result.DO_NOT_GROW);
        }
    }

    @SubscribeEvent
    public void player(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.isCreative() || player.isSpectator()) return;
        ServerLevel level = player.serverLevel();
        if (level.dimension() != Level.OVERWORLD) return;
        BlockPos feet = player.blockPosition();
        BlockPos under = player.getOnPos();
        // thin ice breaks when you sprint on it
        if (player.isSprinting() && level.getBlockState(under).is(Blocks.ICE)
                && level.getBlockState(under.below()).is(Blocks.WATER)
                && level.getRandom().nextInt(10) == 0) {
            level.destroyBlock(under, false);
            level.setBlockAndUpdate(under, Blocks.WATER.defaultBlockState());
        }
        boolean blizzard = season(level) == 3 && level.isThundering() && level.canSeeSky(feet)
                && level.getBrightness(LightLayer.BLOCK, feet) < 10;
        if (blizzard) {
            player.causeFoodExhaustion(0.01F);
            if (player.tickCount % 100 == 0) player.hurt(level.damageSources().freeze(), 1.0F);
        }
    }
}
