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
 * Observed sequence: a player melee-hits the opponent, then places a crystal and detonates it while the knockback
 * still matters ("hit-crystal"). The melee event's pos is the victim's cell. confidence = timing x geometry:
 *   timing    1 when the detonation follows the hit within fullConfidenceTicks, falling linearly to 0 at maxGapTicks
 *   geometry  1 when the crystal is within 2 columns of the victim's (including diagonals), 0.5 three columns away,
 *             0 further; 0.5 when the victim's position was not recorded. Measured where the victim is when the crystal
 *             goes off if the attack knows it (players place it where the knockback is taking them), else where they were hit
 * Each hit makes at most one move, with the first crystal after it that scores. Later crystals of that hit (spam, another
 * spot, a pause) are its follow-up, and so are further hits before that crystal went off. The move is a {@link LedgeCrystal}
 * instead, with the same confidence, when the victim was on a ledge beside that crystal. Both are decided here, once.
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
            GameEvent place = null, hit = null, late = null; // walking back: the crystal's placement, then the hit before it
            for (int j = i - 1; j >= 0 && hit == null && boom.tick() - events.get(j).tick() < maxGapTicks; j--) {
                GameEvent e = events.get(j);
                if (!boom.actor().equals(e.actor())) continue;
                if (place == null && e.type().equals("place_crystal") && boom.pos().equals(e.pos())) {
                    place = e;
                    if (late != null && late.tick() == e.tick()) hit = late; // recordings list a tick's hit after its placements
                } else if (e.type().equals("melee")) {
                    if (place != null) hit = e;
                    else late = e;
                }
            }
            Integer last = spots.get(spot);
            if (hit != null ? used.contains(hit) : last != null && boom.tick() - last <= followUpTicks) {
                spots.put(spot, boom.tick()); // follow-up of a move
                continue;
            }
            // the actor's hits that show where the victim stood: this move's, or without one any just before the crystal
            List<GameEvent> hits = new ArrayList<>();
            for (int j = i - 1; j >= 0 && boom.tick() - events.get(j).tick() < maxGapTicks; j--) {
                GameEvent e = events.get(j);
                if (e.type().equals("melee") && boom.actor().equals(e.actor()) && !used.contains(e) && (hit == null || e.tick() >= hit.tick())) hits.add(e);
            }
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
            BlockPos v = seen != null ? BlockPos.of(seen.x(), seen.y(), seen.z()) : hit.pos(), c = boom.pos();
            if (v == null) notes.add("victim_position_unknown");
            else {
                int d = Math.max(Math.abs(c.x() - v.x()), Math.abs(c.z() - v.z()));
                geometry = d <= 2 ? 1 : d == 3 ? 0.5 : 0;
            }
            double confidence = timing * geometry;
            if (confidence <= 0) continue;
            used.addAll(hits);
            spots.put(spot, boom.tick());
            Map<String, Double> parts = new LinkedHashMap<>();
            parts.put("timing", timing);
            parts.put("geometry", geometry);
            parts.put("gapTicks", (double) (boom.tick() - hit.tick()));
            out.add(ledge == 1 ? new PatternMatch(LedgeCrystal.ID, confidence, parts, List.of(hit, boom), notes)
                    : new PatternMatch(ID, confidence, parts, List.of(hit, place, boom), notes));
        }
        return out;
    }
}
