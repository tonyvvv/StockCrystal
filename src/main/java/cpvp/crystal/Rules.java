package cpvp.crystal;

/**
 * Tunable Crystal PvP rules. Defaults target modern vanilla (1.20+) and are assumptions, not measurements:
 * see docs/MECHANICS.md. Any field can be overridden through {@code options.rules} in a request.
 */
public final class Rules {
    // Explosions
    public double crystalPower = 6.0;
    public double anchorPower = 5.0;
    public String difficulty = "normal";       // easy | normal | hard: scales explosion damage to players
    public boolean truncateExplosionDamage = false; // true reproduces the pre-1.20 integer cast
    public double blockBreakRadius = 3.0;      // weak blocks this close to a blast are removed
    public int invulnerabilityTicks = 10;

    // Reach, measured from the eye
    public double eyeHeight = 1.62;
    public double placeReach = 4.5;
    public double crystalAttackReach = 4.0;    // to the crystal's centre
    public double meleeReach = 3.5;            // feet-to-feet distance
    public boolean crystalNeedsTwoAir = false; // true for pre-1.13 placement rules

    // Action durations in ticks: how long the actor is busy before the next action
    public int placeCrystalTicks = 1;
    public int attackCrystalTicks = 1;
    public int placeAnchorTicks = 2;
    public int chargeAnchorTicks = 2;
    public int detonateAnchorTicks = 1;
    public int placeBlockTicks = 2;
    public int equipTotemTicks = 2;
    public int eatGappleTicks = 32;
    public int throwPearlTicks = 2;
    public int meleeTicks = 1;
    public int meleeCooldownTicks = 13;        // full-strength hits only; placing and hitting crystals is not delayed
    public int waitTicks = 2;

    // Melee knockback: a hit lifts a grounded victim for a while (enables hit-crystal). 0 lift disables it.
    public double knockbackLift = 1.0;
    public int airborneTicks = 10;
    public double walkBlocksPerTick = 0.28;
    public int verticalMoveExtraTicks = 2;

    // Pearls
    public double pearlBlocksPerTick = 1.2;
    public int pearlCooldownTicks = 20;
    public double pearlRange = 24;
    public double pearlDamage = 5;

    // Consumables
    public double totemAbsorption = 8;
    public double gappleAbsorption = 16;
    public int gappleResistance = 1;

    // Candidate caps: bound the branching factor
    public int maxCrystalPlacements = 5;
    public int maxAnchorPlacements = 2;
    public int maxPearlHoles = 2;
    public int maxPearlEscapes = 1;
    public int pearlEscapeDistance = 10;
    public int maxSurroundPlacements = 2;

    /** Returns a description of the first invalid field, or null. */
    public String validate() {
        if (!(crystalPower > 0 && crystalPower <= 64) || !(anchorPower > 0 && anchorPower <= 64)) return "explosion power must be in (0, 64]";
        if (!difficulty.equals("easy") && !difficulty.equals("normal") && !difficulty.equals("hard")) return "difficulty must be easy, normal or hard";
        if (!(blockBreakRadius >= 0 && blockBreakRadius <= 16)) return "blockBreakRadius must be in [0, 16]";
        if (!(placeReach > 0 && placeReach <= 8) || !(crystalAttackReach > 0 && crystalAttackReach <= 8) || !(meleeReach >= 0 && meleeReach <= 8))
            return "reach values must be in (0, 8]";
        int[] ticks = {placeCrystalTicks, attackCrystalTicks, placeAnchorTicks, chargeAnchorTicks, detonateAnchorTicks,
                placeBlockTicks, equipTotemTicks, eatGappleTicks, throwPearlTicks, meleeTicks, waitTicks};
        for (int t : ticks) if (t < 1 || t > 10000) return "action durations must be between 1 and 10000 ticks";
        if (invulnerabilityTicks < 0 || verticalMoveExtraTicks < 0 || pearlCooldownTicks < 0 || meleeCooldownTicks < 0) return "tick values must not be negative";
        if (!(knockbackLift >= 0 && knockbackLift <= 4) || airborneTicks < 1 || airborneTicks > 200) return "knockbackLift must be in [0, 4] and airborneTicks in 1..200";
        if (!(walkBlocksPerTick > 0) || !(pearlBlocksPerTick > 0)) return "speeds must be positive";
        if (!(pearlRange >= 0 && pearlRange <= 256) || !(pearlDamage >= 0)) return "pearlRange must be in [0, 256] and pearlDamage >= 0";
        if (!(totemAbsorption >= 0) || !(gappleAbsorption >= 0) || gappleResistance < 0 || !(eyeHeight >= 0 && eyeHeight <= 3)) return "consumable/eye values out of range";
        int[] caps = {maxCrystalPlacements, maxAnchorPlacements, maxPearlHoles, maxPearlEscapes, maxSurroundPlacements};
        for (int c : caps) if (c < 0 || c > 64) return "candidate caps must be between 0 and 64";
        if (pearlEscapeDistance < 1 || pearlEscapeDistance > 256) return "pearlEscapeDistance must be between 1 and 256";
        return null;
    }
}
