package cpvp.crystal;

/**
 * Evaluation weights. The score is in rough "health point" units from the perspective player's side:
 * +1 is about one point of health advantage. Override through {@code options.weights}.
 */
public final class Weights {
    public double health = 1.0;          // per point of (health + absorption) difference
    public double totem = 10.0;          // per totem held (counted up to totemCap)
    public int totemCap = 4;
    public double totemEquipped = 8.0;   // having a totem in hand right now
    public double hole = 4.0;            // fully in a hole vs fully in the open
    public double threat = 0.3;          // per point of damage a live crystal / charged anchor could deal
    public double tempo = 0.1;           // per tick of being free to act sooner (clamped to +-20 ticks)
    public double crystals = 0.2, anchors = 0.3, pearls = 0.5, gapples = 0.3, obsidian = 0.05; // per item up to resourceCap
    public int resourceCap = 8;
    public double win = 10000.0;         // terminal score; reduced by 1 per tick so faster wins rank higher
}
