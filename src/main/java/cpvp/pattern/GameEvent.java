package cpvp.pattern;

import cpvp.state.BlockPos;
import cpvp.state.Vec3;

/**
 * Something that happened at a tick. Produced by the simulator and, later, by a replay adapter. pos may be null (unknown).
 * opponentPos is the exact feet position of the actor's opponent at that moment, or null when unknown (only a replay
 * knows it). actorPos is the exact feet position of the actor at that moment, or null when unknown (the simulator and a
 * replay know it; request events do not). A replay also reports blocks that appear during the fight as place_block
 * events (pos = the block).
 */
public record GameEvent(int tick, String actor, String type, BlockPos pos, Vec3 opponentPos, Vec3 actorPos) {
    public GameEvent(int tick, String actor, String type, BlockPos pos) {
        this(tick, actor, type, pos, null, null);
    }

    public GameEvent(int tick, String actor, String type, BlockPos pos, Vec3 opponentPos) {
        this(tick, actor, type, pos, opponentPos, null);
    }
}
