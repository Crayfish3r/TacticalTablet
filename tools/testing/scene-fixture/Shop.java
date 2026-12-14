package com.makar.utopia.shop;

import net.minecraft.core.BlockPos;

/** Stand-in for the three coordinates, so a dialogue test does not start Forge registries. */
public final class Shop {
    public enum Station {
        HILL(60,85,22), MEDICAL(53,85,21), MARKET(-304,63,-223);
        private final BlockPos pos;
        Station(int x,int y,int z) { pos=new BlockPos(x,y,z); }
        public BlockPos position() { return pos; }
    }
}
