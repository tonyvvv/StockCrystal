package cpvp.pattern;

import java.util.List;
import java.util.Map;

/** An observed sequence with a confidence in [0,1], the components it was computed from, and notes on missing data. */
public record PatternMatch(String id, double confidence, Map<String, Double> components,
                           List<GameEvent> sequence, List<String> notes) {}
