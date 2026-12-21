package cpvp.state;

/** A delayed effect resolved when game time reaches {@code tick}: a pearl landing or a finished golden apple. */
public record Pending(String kind, int owner, BlockPos target, int tick) {
    public static final String PEARL = "pearl", GAPPLE = "gapple";
}
