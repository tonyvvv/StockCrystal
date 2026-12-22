package cpvp.pattern;

import cpvp.state.BlockPos;
import cpvp.state.Vec3;
import cpvp.state.World;
import java.util.List;

/**
 * Observed: the opponent stands on a ledge and a crystal goes off right beside them at their feet height, on obsidian
 * placed during the fight in the drop level with the block they stand on ("ledge crystal"). A hit first is optional: a
 * hit-crystal on a ledge is a ledge crystal, scored like a {@link HitCrystal}, which decides both so a move never gets
 * both labels. Where they stood comes from the crystal attack ({@link GameEvent#opponentPos()}, which a replay of a
 * recording has) or from the actor's hits on them before it, since a hit knocks them off the ledge or into the air before
 * the crystal goes off. Without a hit, confidence = geometry:
 *   1    they stand on the ground (not in the air) on a block in a column touching the crystal's, the crystal is level with
 *        their feet, and its block was placed during the fight (a place_block event) with a side open (it sits in a drop,
 *        not in a floor that was there all along)
 *   0.5  the same without block data (note geometry_unknown)
 * Crystals blown up on the same spot afterwards, each within HitCrystal.followUpTicks of the last, are its follow-up: how
 * many still hit depends on what is behind the opponent, so they never count as more ledge crystals.
 */
public final class LedgeCrystal implements PatternDetector {
    public static final String ID = "ledge_crystal";
    private static final double HALF_WIDTH = 0.3; // a player is 0.6 wide
    static final double ON_GROUND = 1e-4; // standing feet are exactly on a block
    private final HitCrystal moves = new HitCrystal(); // decides both labels, with HitCrystal's default settings

    @Override public String id() { return ID; }

    @Override
    public List<PatternMatch> detect(List<GameEvent> events, World world) {
        return moves.moves(events, world).stream().filter(m -> m.id().equals(ID)).toList();
    }

    /** geometry of the crystal attacked at events[i]: the best of where the victim was then and where {@code hits} found them. */
    static double geometry(List<GameEvent> events, int i, World world, List<GameEvent> hits) {
        GameEvent boom = events.get(i);
        BlockPos c = boom.pos(), base = new BlockPos(c.x(), c.y() - 1, c.z());
        boolean placed = false;
        for (int j = i - 1; j >= 0 && !placed; j--) placed = events.get(j).type().equals("place_block") && base.equals(events.get(j).pos());
        if (!placed) return 0;
        double best = geometry(world, c, boom.opponentPos());
        for (GameEvent e : hits)
            best = Math.max(best, geometry(world, c, e.opponentPos() != null ? e.opponentPos()
                    : e.pos() == null ? null : new Vec3(e.pos().x() + 0.5, e.pos().y(), e.pos().z() + 0.5))); // a hit without a replay: standing in the victim's cell
        return best;
    }

    /** 1 if a crystal at c, on a block placed during the fight, is a ledge crystal on someone with feet at v; 0 if not or v is unknown; 0.5 if blocks are unknown. */
    static double geometry(World w, BlockPos c, Vec3 v) {
        if (v == null) return 0;
        long feet = Math.round(v.y());
        if (Math.abs(v.y() - feet) > ON_GROUND || c.y() != feet) return 0; // in the air (a hit knocks them up), or not level with their feet
        boolean beside = false; // a block they stand on, under any part of them, in a column touching the crystal's
        for (int x = (int) Math.floor(v.x() - HALF_WIDTH + ON_GROUND); x <= (int) Math.floor(v.x() + HALF_WIDTH - ON_GROUND); x++)
            for (int z = (int) Math.floor(v.z() - HALF_WIDTH + ON_GROUND); z <= (int) Math.floor(v.z() + HALF_WIDTH - ON_GROUND); z++)
                if (Math.max(Math.abs(c.x() - x), Math.abs(c.z() - z)) <= 1 && (w == null || World.solid(w.get(x, c.y() - 1, z)))) beside = true;
        if (!beside) return 0;
        if (w == null) return 0.5;
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
            if (World.passable(w.get(c.x() + d[0], c.y() - 1, c.z() + d[1]))) return 1; // the crystal's block sits in a drop
        return 0; // a block filled into a flat floor
    }
}
