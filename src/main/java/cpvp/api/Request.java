package cpvp.api;

import cpvp.core.GameMode;
import cpvp.pattern.GameEvent;
import cpvp.search.Limits;
import cpvp.state.GameState;
import java.util.List;

/** A validated analysis request. {@code tick} is the snapshot's absolute tick; state ticks are relative to it. */
public record Request(GameMode mode, GameState state, int perspective, int tick, Limits limits,
                      List<GameEvent> events, List<String> assumedFields) {}
