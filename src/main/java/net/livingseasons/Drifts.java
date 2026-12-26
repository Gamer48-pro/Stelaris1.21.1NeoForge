package net.livingseasons;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;

/** Remembers snow blocks made by the mod, so player builds never melt. */
public class Drifts extends SavedData {
    private final Set<Long> blocks = new HashSet<>();

    public static Drifts get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(Drifts::new, Drifts::load), "livingseasons_drifts");
    }

    private static Drifts load(CompoundTag tag, HolderLookup.Provider provider) {
        Drifts data = new Drifts();
        for (long pos : tag.getLongArray("blocks")) data.blocks.add(pos);
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putLongArray("blocks", blocks.stream().mapToLong(Long::longValue).toArray());
        return tag;
    }

    public boolean has(ServerLevel level, BlockPos pos) {
        return blocks.contains(pos.asLong()) && level.getBlockState(pos).is(Blocks.SNOW_BLOCK);
    }

    public void add(BlockPos pos) {
        if (blocks.add(pos.asLong())) setDirty();
    }

    public void remove(BlockPos pos) {
        if (blocks.remove(pos.asLong())) setDirty();
    }
}
