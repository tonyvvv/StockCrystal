package cpvp.pattern;

import cpvp.state.World;
import java.util.List;

/** Finds an action pattern in a time-ordered event list. Detection never feeds back into scoring. */
public interface PatternDetector {
    String id();

    /** {@code world} supplies geometry and may be null when block data is unavailable. */
    List<PatternMatch> detect(List<GameEvent> events, World world);

    /** Timing confidence: 1 up to {@code full} ticks, falling linearly to 0 at {@code max} ticks. */
    static double timing(int gap, int full, int max) {
        return gap <= full ? 1 : gap >= max ? 0 : 1 - (gap - full) / (double) (max - full);
    }
}
