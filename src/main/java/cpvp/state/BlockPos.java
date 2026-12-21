package cpvp.state;

/** Integer block coordinate. Ordering (x, then y, then z) is used wherever the engine needs a deterministic tie-break. */
public record BlockPos(int x, int y, int z) implements Comparable<BlockPos> {
    @Override
    public int compareTo(BlockPos o) {
        if (x != o.x) return Integer.compare(x, o.x);
        if (y != o.y) return Integer.compare(y, o.y);
        return Integer.compare(z, o.z);
    }

    public static BlockPos of(double x, double y, double z) {
        return new BlockPos((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }
}
