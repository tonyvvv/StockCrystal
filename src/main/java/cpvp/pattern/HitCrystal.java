package cpvp.pattern;

import cpvp.state.BlockPos;
import cpvp.state.Vec3;
import cpvp.state.World;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A hit-crystal as players define it: hit the opponent into the air, then place a crystal (on obsidian put down for it,
 * or already there) and blow it up while they are still in the air. Observed steps, all by one player:
 *   melee -> [place_block: the crystal's obsidian, when it goes down after the hit] -> place_crystal -> attack_crystal,
 *   with the victim in the air when it goes off (feet not at a whole block's height, as a replay records them).
 * The melee event's pos is the victim's cell; the hit is the last one before the crystal was placed.
 * confidence = timing x geometry x airborne:
 *   timing    1 when the detonation follows the hit within fullConfidenceTicks, falling linearly to 0 at maxGapTicks
 *   geometry  1 when the crystal is within 2 columns of the victim's (including diagonals), 0.5 three columns away,
 *             0 further; 0.5 when the victim's position was not recorded. Measured where the victim is when the crystal
 *             goes off if the attack knows it (players place it where the knockback is taking them), else where they were hit
 *   airborne  1 in the air when it goes off, 0 standing; 0.5 when the attack does not say where they were (note airborne_unknown)
 * Each hit makes at most one move, with the first crystal after it that scores. Later crystals of that hit (spam, another
 * spot, a pause) are its follow-up, and so are further hits before that crystal went off. The move is a {@link LedgeCrystal}
 * instead, scored by timing x geometry, when the victim was on a ledge beside that crystal. Both are decided here, once.
 */
public final class HitCrystal implements PatternDetector {
    public static final String ID = "hit_crystal";
    public int fullConfidenceTicks = 10;
    public int maxGapTicks = 20;
    /** Crystals on the spot of a move, each within this many ticks of the last, are its follow-up, also after the hit's window. */
    public int followUpTicks = 10;

    @Override public String id() { return ID; }

    @Override
    public List<PatternMatch> detect(List<GameEvent> events, World world) {
        return moves(events, world).stream().filter(m -> m.id().equals(ID)).toList();
    }

    /** Hit crystals and ledge crystals in order, each move once. */
    List<PatternMatch> moves(List<GameEvent> events, World world) {
        List<PatternMatch> out = new ArrayList<>();
        Set<GameEvent> used = new HashSet<>(); // hits that are part of a move already
        Map<String, Integer> spots = new HashMap<>(); // actor and crystal spot -> tick of the last crystal of a move there
        for (int i = 0; i < events.size(); i++) {
            GameEvent boom = events.get(i);
            if (!boom.type().equals("attack_crystal") || boom.actor() == null || boom.pos() == null) continue;
            String spot = boom.actor() + " " + boom.pos();
            BlockPos c = boom.pos(), base = new BlockPos(c.x(), c.y() - 1, c.z());
            GameEvent place = null, obsidian = null; // walking back: the crystal's placement and the obsidian under it
            List<GameEvent> melees = new ArrayList<>(); // the actor's hits, latest first
            for (int j = i - 1; j >= 0 && boom.tick() - events.get(j).tick() < maxGapTicks; j--) {
                GameEvent e = events.get(j);
                if (obsidian == null && e.type().equals("place_block") && base.equals(e.pos()) && (e.actor() == null || e.actor().equals(boom.actor())))
                    obsidian = e; // the attacker's, or someone's: a replay does not know who placed a block
                if (!boom.actor().equals(e.actor())) continue;
                if (place == null && e.type().equals("place_crystal") && c.equals(e.pos())) place = e;
                else if (e.type().equals("melee")) melees.add(e);
            }
            // The hit: the last one before the crystal was placed. Ticks decide, not list order: recordings list a tick's
            // hits after its placements.
            GameEvent hit = place == null ? null : latest(melees, place.tick());
            boolean obsidianAfterHit = hit != null && obsidian != null && obsidian.tick() >= hit.tick() && obsidian.tick() <= place.tick();
            Integer last = spots.get(spot);
            if (hit != null ? used.contains(hit) : last != null && boom.tick() - last <= followUpTicks) {
                spots.put(spot, boom.tick()); // follow-up of a move
                continue;
            }
            // the actor's hits that show where the victim stood: this move's, or without one any just before the crystal
            List<GameEvent> hits = new ArrayList<>();
            for (GameEvent e : melees) if (!used.contains(e) && (hit == null || e.tick() >= hit.tick())) hits.add(e);
            double ledge = LedgeCrystal.geometry(events, i, world, hits);

            if (hit == null) { // a ledge crystal on its own, or nothing
                if (ledge == 0) continue;
                used.addAll(hits);
                spots.put(spot, boom.tick());
                out.add(new PatternMatch(LedgeCrystal.ID, ledge, Map.of("geometry", ledge), hits.isEmpty() ? List.of(boom) : List.of(hits.get(0), boom),
                        ledge < 1 ? List.of("geometry_unknown") : List.of()));
                continue;
            }
            List<String> notes = new ArrayList<>();
            double timing = PatternDetector.timing(boom.tick() - hit.tick(), fullConfidenceTicks, maxGapTicks);
            double geometry = 0.5;
            Vec3 seen = boom.opponentPos();
            BlockPos v = seen != null ? BlockPos.of(seen.x(), seen.y(), seen.z()) : hit.pos();
            if (v == null) notes.add("victim_position_unknown");
            else {
                int d = Math.max(Math.abs(c.x() - v.x()), Math.abs(c.z() - v.z()));
                geometry = d <= 2 ? 1 : d == 3 ? 0.5 : 0;
            }
            Map<String, Double> parts = new LinkedHashMap<>();
            parts.put("timing", timing);
            parts.put("geometry", geometry);
            double confidence = timing * geometry;
            if (ledge < 1) {
                double airborne = seen == null ? 0.5 : inAir(seen) ? 1 : 0;
                if (seen == null) notes.add("airborne_unknown");
                parts.put("airborne", airborne);
                confidence *= airborne;
            }
            parts.put("gapTicks", (double) (boom.tick() - hit.tick()));
            if (confidence <= 0) continue;
            used.addAll(hits);
            spots.put(spot, boom.tick());
            out.add(ledge == 1 ? new PatternMatch(LedgeCrystal.ID, confidence, parts, List.of(hit, boom), notes)
                    : new PatternMatch(ID, confidence, parts, obsidianAfterHit ? List.of(hit, obsidian, place, boom) : List.of(hit, place, boom), notes));
        }
        return out;
    }

    /** The latest of {@code melees} (latest first) at or before {@code tick}, or null. */
    private static GameEvent latest(List<GameEvent> melees, int tick) {
        for (GameEvent e : melees) if (e.tick() <= tick) return e;
        return null;
    }

    /** Feet not resting on a block: a replay gives a standing player's feet a whole-block height. */
    // shortcut: someone standing on a slab or another part-height block reads as in the air; check the block below if arenas have them
    static boolean inAir(Vec3 v) {
        return Math.abs(v.y() - Math.round(v.y())) > LedgeCrystal.ON_GROUND;
    }
}
