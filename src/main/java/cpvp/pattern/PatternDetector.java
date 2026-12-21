package cpvp.pattern;

import cpvp.state.World;
import java.util.List;

/** Finds an action pattern in a time-ordered event list. Detection never feeds back into scoring. */
public interface PatternDetector {
    String id();

    /** {@code world} supplies geometry and may be null when block data is unavailable. */
    List<PatternMatch> detect(List<GameEvent> events, World world);
}
