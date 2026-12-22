package cpvp.pattern;

import cpvp.state.BlockPos;
import cpvp.state.World;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Observed sequence: a player detonates an anchor and places a new anchor in the same block position right away
 * ("airplace" / air anchor). confidence = timing x geometry:
 *   timing    1 when the placement follows within fullConfidenceTicks, falling linearly to 0 at maxGapTicks
 *   geometry  1 when no solid block touches the position (the old anchor was the only thing to place against),
 *             0.5 when a neighbouring block would have allowed an ordinary placement, or when blocks are unknown
 */
public final class AirAnchorPlace implements PatternDetector {
    public static final String ID = "air_anchor";
    public int fullConfidenceTicks = 1;
    public int maxGapTicks = 4;

    @Override public String id() { return ID; }

    @Override
    public List<PatternMatch> detect(List<GameEvent> events, World world) {
        List<PatternMatch> out = new ArrayList<>();
        for (int i = 0; i < events.size(); i++) {
            GameEvent place = events.get(i);
            if (!place.type().equals("place_anchor") || place.actor() == null || place.pos() == null) continue;
            GameEvent det = null;
            for (int j = i - 1; j >= 0 && det == null && place.tick() - events.get(j).tick() < maxGapTicks; j--) {
                GameEvent e = events.get(j);
                if (e.type().equals("detonate_anchor") && place.actor().equals(e.actor()) && place.pos().equals(e.pos())) det = e;
            }
            if (det == null) continue;

            List<String> notes = new ArrayList<>();
            double timing = PatternDetector.timing(place.tick() - det.tick(), fullConfidenceTicks, maxGapTicks);
            double geometry = geometry(world, place.pos(), notes);
            Map<String, Double> parts = new LinkedHashMap<>();
            parts.put("timing", timing);
            parts.put("geometry", geometry);
            parts.put("gapTicks", (double) (place.tick() - det.tick()));
            out.add(new PatternMatch(ID, timing * geometry, parts, List.of(det, place), notes));
        }
        return out;
    }

    private static double geometry(World w, BlockPos p, List<String> notes) {
        if (w == null) { notes.add("geometry_unknown"); return 0.5; }
        int[][] faces = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        boolean unknown = false, support = false;
        for (int[] f : faces) {
            byte b = w.get(p.x() + f[0], p.y() + f[1], p.z() + f[2]);
            if (b == World.UNKNOWN) unknown = true;
            else if (World.solid(b)) support = true;
        }
        if (support) { notes.add("placement_had_support"); return 0.5; }
        if (unknown) { notes.add("geometry_unknown"); return 0.5; }
        return 1;
    }
}
