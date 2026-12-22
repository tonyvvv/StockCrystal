package cpvp.pattern;

import cpvp.state.BlockPos;
import cpvp.state.Vec3;
import cpvp.state.World;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A flower anchor as players define it: an anchor on top of obsidian that is level with the placer's feet, so the anchor
 * is at their head level, charged and blown up. The obsidian may already be there; players often ledge crystal and then
 * flower anchor on that same obsidian, which is two moves. Observed steps, all by one player on one anchor:
 *   place_anchor -> [charge_anchor: their last charge of it, when seen; the blast proves it was charged] -> detonate_anchor
 * The anchor is the one the blast destroyed: the last placed in that spot. It only counts once it has blown up.
 * confidence = timing x base x level:
 *   timing  1 when the anchor blows up within fullConfidenceTicks of its placement, falling linearly to 0 at maxGapTicks
 *   base    1 when the block under the anchor is obsidian, 0 for any other block; 0.5 when it is unknown (note base_unknown)
 *   level   1 when the placer stood on the ground with their feet level with that block, 0 in the air or at another
 *           height; 0.5 when the placement does not say where they stood (note actor_pos_unknown)
 */
public final class FlowerAnchor implements PatternDetector {
    public static final String ID = "flower_anchor";
    public int fullConfidenceTicks = 10;
    public int maxGapTicks = 20;
    /** How long a hit keeps its victim in the air in a searched line: the rules' airborneTicks, which CrystalMode passes on. */
    public int airborneTicks = 10;
    private static final double HALF_WIDTH = 0.3, EDGE = 1e-4; // a player is 0.6 wide; a box only touching a cell's side is not over it
    // shortcut: feet within 0.05 of a whole block count as standing (the other player's positions are client-smoothed, so a
    // remote player just above a block passes too) and feet exactly on one need no block under them unless a hit just lifted
    // them. A recorded opponent's feet are often a few thousandths off, as a jump's are over air (1.0013 above take-off), so
    // when a blast since their position was taken has broken the floor under them they read as in the air and that flower
    // anchor is missed; use an on-ground flag instead if events ever carry one
    private static final double STANDING = 0.05;

    @Override public String id() { return ID; }

    @Override
    public List<PatternMatch> detect(List<GameEvent> events, World world) {
        List<PatternMatch> out = new ArrayList<>();
        for (int i = 0; i < events.size(); i++) {
            GameEvent boom = events.get(i);
            if (!boom.type().equals("detonate_anchor") || boom.actor() == null || boom.pos() == null) continue;
            int p = -1; // walking back: the placement of the anchor that blew up, and its last charge
            GameEvent charge = null;
            for (int j = i - 1; j >= 0 && p < 0 && boom.tick() - events.get(j).tick() < maxGapTicks; j--) {
                GameEvent e = events.get(j);
                if (!boom.pos().equals(e.pos())) continue;
                if (e.type().equals("detonate_anchor")) break; // an earlier anchor in that spot
                if (e.type().equals("place_anchor")) p = j;
                else if (charge == null && e.type().equals("charge_anchor") && boom.actor().equals(e.actor())) charge = e;
            }
            if (p < 0 || !boom.actor().equals(events.get(p).actor())) continue;
            GameEvent place = events.get(p);

            List<String> notes = new ArrayList<>();
            int gap = boom.tick() - place.tick();
            double timing = PatternDetector.timing(gap, fullConfidenceTicks, maxGapTicks);
            double base = base(world, place.pos(), notes);
            double level = level(events, p, world, notes);
            double confidence = timing * base * level;
            if (confidence <= 0) continue;
            Map<String, Double> parts = new LinkedHashMap<>();
            parts.put("timing", timing);
            parts.put("base", base);
            parts.put("level", level);
            parts.put("gapTicks", (double) gap);
            out.add(new PatternMatch(ID, confidence, parts, charge == null ? List.of(place, boom) : List.of(place, charge, boom), notes));
        }
        return out;
    }

    /** 1 when the anchor at a sits on obsidian, 0 on any other block, 0.5 when that block is unknown. */
    private static double base(World w, BlockPos a, List<String> notes) {
        byte b = w == null ? World.UNKNOWN : w.get(a.x(), a.y() - 1, a.z());
        if (b == World.UNKNOWN) { notes.add("base_unknown"); return 0.5; }
        return b == World.OBSIDIAN ? 1 : 0;
    }

    /** 1 when the placer (events[p]) stood on the ground with their feet level with the block under the anchor, 0 if not, 0.5 if unknown. */
    private double level(List<GameEvent> events, int p, World w, List<String> notes) {
        GameEvent place = events.get(p);
        Vec3 v = place.actorPos();
        if (v == null) { notes.add("actor_pos_unknown"); return 0.5; }
        long feet = Math.round(v.y());
        if (Math.abs(v.y() - feet) > STANDING || place.pos().y() - 1 != feet) return 0; // in the air, or not level
        if (w == null) return 1;
        boolean known = false; // a block to stand on under some part of them; not checked when all those cells are unknown
        for (int x = (int) Math.floor(v.x() - HALF_WIDTH + EDGE); x <= (int) Math.floor(v.x() + HALF_WIDTH - EDGE); x++)
            for (int z = (int) Math.floor(v.z() - HALF_WIDTH + EDGE); z <= (int) Math.floor(v.z() + HALF_WIDTH - EDGE); z++) {
                byte b = w.get(x, (int) feet - 1, z);
                if (World.solid(b)) return 1;
                if (b != World.UNKNOWN) known = true;
            }
        if (!known) return 1;
        // Nothing to stand on under them. The blocks are from later (a searched line's end, a replay's frame before the blast),
        // when a blast may have broken that floor, so feet exactly on a block still stand on it, unless a hit just lifted them.
        return Math.abs(v.y() - feet) <= LedgeCrystal.ON_GROUND && !lifted(events, p, v, feet) ? 1 : 0;
    }

    /**
     * A hit by someone else less than airborneTicks before the placement at events[p] that found the placer lower in the
     * column they are in: the simulator lifts a hit player straight up by a whole block, and they stay in the air until they
     * land. A melee event's pos is the victim's feet cell.
     */
    private boolean lifted(List<GameEvent> events, int p, Vec3 v, long feet) {
        GameEvent place = events.get(p);
        for (int j = p - 1; j >= 0 && place.tick() - events.get(j).tick() < airborneTicks; j--) {
            GameEvent e = events.get(j);
            BlockPos c = e.pos();
            if (e.type().equals("melee") && !place.actor().equals(e.actor()) && c != null && c.y() < feet
                    && c.x() == Math.floor(v.x()) && c.z() == Math.floor(v.z())) return true;
        }
        return false;
    }
}
