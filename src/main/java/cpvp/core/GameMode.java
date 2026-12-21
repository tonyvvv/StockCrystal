package cpvp.core;

import cpvp.action.Action;
import cpvp.pattern.GameEvent;
import cpvp.pattern.PatternDetector;
import cpvp.state.GameState;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Everything mode-specific: which actions exist, what they do, and how positions are scored.
 * Search and the API only talk to this interface, so another Minecraft mode is a new implementation of it.
 */
public interface GameMode {
    String id();

    /** Plausible legal actions for {@code state.actor()}, in a deterministic order. Never empty while the game is running. */
    List<Action> generate(GameState state);

    /** Returns the successor state; the input is not modified. Events are appended to {@code events} when non-null. */
    GameState apply(GameState state, Action action, List<GameEvent> events);

    /** Names of the evaluation factors, parallel to {@link #factors}. */
    String[] factorNames();

    /** Weighted factor contributions from {@code perspective}'s point of view. The raw score is their sum. */
    double[] factors(GameState state, int perspective);

    default double score(GameState state, int perspective) {
        double s = 0;
        for (double f : factors(state, perspective)) s += f;
        return s;
    }

    List<PatternDetector> patterns();

    /** Effective rules and weights, echoed in results so an analysis can be reproduced. */
    JsonObject describeConfig();
}
