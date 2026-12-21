package cpvp.search;

/** Search bounds. The search stops at whichever is hit first. */
public record Limits(int maxDepth, long maxNodes, long maxTimeMs) {
    public static final int HARD_MAX_DEPTH = 64;
    public static final long HARD_MAX_NODES = 50_000_000L, HARD_MAX_TIME_MS = 600_000L;
    public static final Limits DEFAULT = new Limits(4, 200_000, 5_000);

    public Limits {
        if (maxDepth < 1 || maxDepth > HARD_MAX_DEPTH) throw new IllegalArgumentException("maxDepth must be 1.." + HARD_MAX_DEPTH);
        if (maxNodes < 1 || maxNodes > HARD_MAX_NODES) throw new IllegalArgumentException("maxNodes must be 1.." + HARD_MAX_NODES);
        if (maxTimeMs < 1 || maxTimeMs > HARD_MAX_TIME_MS) throw new IllegalArgumentException("maxTimeMs must be 1.." + HARD_MAX_TIME_MS);
    }
}
