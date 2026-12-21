package cpvp.pattern;

import cpvp.state.BlockPos;
import cpvp.state.World;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Observed sequence: a player detonates a respawn anchor, then throws a pearl that lands in a hole.
 * confidence = timing x geometry x landingObserved, each in [0,1]:
 *   timing          1 when the throw follows the detonation within fullConfidenceTicks, falling linearly to 0 at maxGapTicks
 *   geometry        1 for a hole (4 blast-resistant sides + blast-resistant floor), 0.5 for a near-hole (one of those five
 *                   missing), 0 otherwise; 0.5 when the blocks are unknown
 *   landingObserved 1 when a pearl_land event was seen, 0.8 when only the throw's target is known
 */
public final class PearlToHoleAfterAnchor implements PatternDetector {
    public static final String ID = "pearl_to_hole_after_anchor";
    public int fullConfidenceTicks = 10;
    public int maxGapTicks = 40;

    @Override public String id() { return ID; }

    @Override
    public List<PatternMatch> detect(List<GameEvent> events, World world) {
        List<PatternMatch> out = new ArrayList<>();
        for (int i = 0; i < events.size(); i++) {
            GameEvent thrown = events.get(i);
            if (!thrown.type().equals("throw_pearl") || thrown.actor() == null) continue;

            GameEvent anchor = null; // latest detonation by the same player at or before the throw
            for (int j = 0; j < events.size(); j++) {
                GameEvent e = events.get(j);
                if (e.type().equals("detonate_anchor") && thrown.actor().equals(e.actor()) && e.tick() <= thrown.tick()
                        && (e.tick() < thrown.tick() || j < i) && (anchor == null || e.tick() >= anchor.tick())) anchor = e;
            }
            if (anchor == null) continue;
            int gap = thrown.tick() - anchor.tick();
            if (gap > maxGapTicks) continue;

            GameEvent land = null; // this throw's landing: the first one by the same player after it
            for (int j = 0; j < events.size() && land == null; j++) {
                GameEvent e = events.get(j);
                if (e.type().equals("pearl_land") && thrown.actor().equals(e.actor())
                        && (e.tick() > thrown.tick() || (e.tick() == thrown.tick() && j > i))) land = e;
            }

            List<String> notes = new ArrayList<>();
            double timing = gap <= fullConfidenceTicks ? 1 : 1 - (gap - fullConfidenceTicks) / (double) (maxGapTicks - fullConfidenceTicks);
            double observed = 1;
            BlockPos cell = land != null ? land.pos() : null;
            if (cell == null) {
                cell = thrown.pos();
                observed = 0.8;
                notes.add("landing_not_observed");
            }
            double geometry = geometry(world, cell, notes);
            double confidence = timing * geometry * observed;
            if (confidence <= 0) continue;

            Map<String, Double> parts = new LinkedHashMap<>();
            parts.put("timing", timing);
            parts.put("geometry", geometry);
            parts.put("landingObserved", observed);
            parts.put("gapTicks", (double) gap);
            List<GameEvent> seq = new ArrayList<>(List.of(anchor, thrown));
            if (land != null) seq.add(land);
            out.add(new PatternMatch(ID, confidence, parts, seq, notes));
        }
        return out;
    }

    private static double geometry(World w, BlockPos c, List<String> notes) {
        if (w == null || c == null) { notes.add("geometry_unknown"); return 0.5; }
        int x = c.x(), y = c.y(), z = c.z();
        byte[] shell = {w.get(x, y - 1, z), w.get(x + 1, y, z), w.get(x - 1, y, z), w.get(x, y, z + 1), w.get(x, y, z - 1)};
        int resistant = 0;
        boolean unknown = false;
        for (byte b : shell) {
            if (World.blastResistant(b)) resistant++;
            if (b == World.UNKNOWN) unknown = true;
        }
        if (resistant == 5) return 1;
        if (unknown) { notes.add("geometry_unknown"); return 0.5; }
        return resistant == 4 ? 0.5 : 0;
    }
}
