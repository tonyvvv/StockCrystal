package cpvp.crystal;

import cpvp.state.BlockPos;
import cpvp.state.GameState;
import cpvp.state.PlayerState;
import cpvp.state.World;

/** Static evaluation as a sum of named, weighted factors. See docs/MECHANICS.md for what each one means. */
final class CrystalEvaluator {
    static final String[] NAMES = {"terminal", "health", "totems", "totemEquipped", "position", "threat", "resources", "tempo"};

    private final Rules r;
    private final Weights w;

    CrystalEvaluator(Rules r, Weights w) { this.r = r; this.w = w; }

    double[] factors(GameState s, int persp) {
        PlayerState me = s.players[persp], opp = s.players[1 - persp];
        double[] f = new double[NAMES.length];
        if (s.isOver()) {
            // Both dead in the same blast is a draw (0). Earlier wins and later losses score better.
            int end = Math.min(me.readyTick, opp.readyTick);
            if (me.alive) f[0] = w.win - end;
            else if (opp.alive) f[0] = -w.win + end;
            return f;
        }
        f[1] = w.health * (me.effectiveHealth() - opp.effectiveHealth());
        f[2] = w.totem * (Math.min(me.totems, w.totemCap) - Math.min(opp.totems, w.totemCap));
        f[3] = w.totemEquipped * (bit(me.totemEquipped && me.totems > 0) - bit(opp.totemEquipped && opp.totems > 0));
        f[4] = w.hole * (cover(s.world, me) - cover(s.world, opp));
        f[5] = w.threat * (liveThreat(s, opp) - liveThreat(s, me));
        f[6] = w.crystals * capDiff(me.crystals, opp.crystals) + w.anchors * capDiff(Math.min(me.anchors, me.glowstone), Math.min(opp.anchors, opp.glowstone))
                + w.pearls * capDiff(me.pearls, opp.pearls) + w.gapples * capDiff(me.gapples, opp.gapples) + w.obsidian * capDiff(me.obsidian, opp.obsidian);
        f[7] = w.tempo * Math.max(-20, Math.min(20, opp.readyTick - me.readyTick));
        return f;
    }

    private static int bit(boolean b) { return b ? 1 : 0; }

    private double capDiff(int a, int b) { return Math.min(a, w.resourceCap) - Math.min(b, w.resourceCap); }

    /** 0 (open ground) .. 1 (hole): share of blast-resistant sides, halved if the floor is not blast resistant. */
    private static double cover(World world, PlayerState p) {
        BlockPos f = BlockPos.of(p.x, p.y, p.z);
        double c = world.holeSides(f.x(), f.y(), f.z()) / 4.0;
        return World.blastResistant(world.get(f.x(), f.y() - 1, f.z())) ? c : c / 2;
    }

    /** Damage already-placed crystals and charged anchors near the player could deal to them, capped at their effective health. */
    private double liveThreat(GameState s, PlayerState p) {
        double sum = 0;
        for (BlockPos c : s.crystals) sum += Combat.estimate(s.world, p, c.x() + 0.5, c.y(), c.z() + 0.5, r.crystalPower, r);
        if (s.anchorsExplode) {
            BlockPos f = BlockPos.of(p.x, p.y, p.z);
            for (int x = f.x() - 3; x <= f.x() + 3; x++)
                for (int y = f.y() - 2; y <= f.y() + 3; y++)
                    for (int z = f.z() - 3; z <= f.z() + 3; z++)
                        if (s.world.get(x, y, z) == World.ANCHOR_CHARGED)
                            // The anchor block vanishes before it explodes, so estimate without it.
                            sum += Combat.estimate(s.world.with(x, y, z, World.AIR), p, x + 0.5, y + 0.5, z + 0.5, r.anchorPower, r);
        }
        return Math.min(sum, p.effectiveHealth());
    }
}
