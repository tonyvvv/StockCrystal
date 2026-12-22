package cpvp.state;

/** Mutable per-player record; copied by {@link GameState#copy()}. Ticks are relative to the snapshot tick (snapshot = 0). */
public final class PlayerState implements Cloneable {
    public String id;
    public double x, y, z;                 // feet position
    public double health, absorption;
    public boolean alive = true;

    public double armor, toughness;        // armor points / toughness totals
    public int protection, blastProtection, featherFalling; // summed enchantment levels across pieces
    public int resistance;                 // effect level, 0 = none

    public int crystals, anchors, glowstone, pearls, totems, gapples, obsidian;
    public boolean totemEquipped;          // one of `totems` is in a hand
    public double meleeDamage;             // raw weapon hit, 0 = no weapon modeled

    public int readyTick;                  // first tick this player may act again
    public int pearlReadyTick;             // pearl cooldown end
    public int meleeReadyTick;             // attack cooldown end
    public int hurtTick = -1000;           // start of the current invulnerability window
    public double hurtAmount;              // largest raw hit inside that window

    public double effectiveHealth() { return health + absorption; }

    @Override
    public PlayerState clone() {
        try { return (PlayerState) super.clone(); }
        catch (CloneNotSupportedException e) { throw new AssertionError(e); }
    }
}
