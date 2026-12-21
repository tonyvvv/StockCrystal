package cpvp.api;

/**
 * Values substituted for player fields a snapshot leaves out (replays often cannot see an inventory).
 * Every substitution is listed in the result under uncertainty.assumedFields. Override via {@code options.assumptions}.
 */
public final class Assumptions {
    public double absorption = 0;
    public double armor = 20, toughness = 12;   // full netherite
    public int protection = 16;                 // Protection IV on four pieces
    public int blastProtection = 0, featherFalling = 4, resistance = 0;
    public int crystals = 64, anchors = 8, glowstone = 8, pearls = 16, totems = 4, gapples = 8, obsidian = 64;
    public boolean totemEquipped = true;
    public double meleeDamage = 8;
}
