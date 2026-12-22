package cpvp.state;

/** A delayed effect resolved when game time reaches {@code tick}: a pearl landing, a finished golden apple, or a knocked-up player landing. */
public record Pending(String kind, int owner, BlockPos target, int tick) {
    public static final String PEARL = "pearl", GAPPLE = "gapple", LAND = "land";
}
