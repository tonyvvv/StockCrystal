package cpvp.pattern;

import cpvp.state.World;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Observed: one player blows up anchors back to back, each under maxGapTicks (half a second) after the one before;
 * further apart they are separate anchors, not one move. Two in a row is a "double anchor", three or more a "triple
 * anchor"; each run is reported once and components.anchors says how many it had.
 */
public final class MultiAnchor implements PatternDetector {
    public static final String DOUBLE = "double_anchor", TRIPLE = "triple_anchor";
    public int maxGapTicks = 10;

    @Override public String id() { return DOUBLE; }

    @Override
    public List<PatternMatch> detect(List<GameEvent> events, World world) {
        List<PatternMatch> out = new ArrayList<>();
        Map<String, List<GameEvent>> runs = new HashMap<>(); // actor -> their current run of anchors
        for (GameEvent e : events) {
            if (!e.type().equals("detonate_anchor") || e.actor() == null) continue;
            List<GameEvent> run = runs.get(e.actor());
            if (run != null && e.tick() - run.get(run.size() - 1).tick() < maxGapTicks) run.add(e);
            else {
                if (run != null) report(run, out);
                runs.put(e.actor(), new ArrayList<>(List.of(e)));
            }
        }
        runs.values().forEach(run -> report(run, out));
        out.sort(Comparator.comparingInt(m -> m.sequence().get(0).tick()));
        return out;
    }

    private static void report(List<GameEvent> run, List<PatternMatch> out) {
        if (run.size() < 2) return;
        int slowest = 0;
        for (int i = 1; i < run.size(); i++) slowest = Math.max(slowest, run.get(i).tick() - run.get(i - 1).tick());
        Map<String, Double> parts = new LinkedHashMap<>();
        parts.put("anchors", (double) run.size());
        parts.put("slowestGapTicks", (double) slowest);
        out.add(new PatternMatch(run.size() == 2 ? DOUBLE : TRIPLE, 1, parts, List.copyOf(run), List.of()));
    }
}
