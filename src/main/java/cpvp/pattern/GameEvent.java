package cpvp.pattern;

import cpvp.state.BlockPos;

/** Something that happened at a tick. Produced by the simulator and, later, by a replay adapter. pos may be null (unknown). */
public record GameEvent(int tick, String actor, String type, BlockPos pos) {}
