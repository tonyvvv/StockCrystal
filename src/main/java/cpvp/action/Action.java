package cpvp.action;

import cpvp.state.BlockPos;

/** One atomic player action. {@code type()} is the stable wire name used in the API and in pattern events. */
public interface Action {
    String type();

    /** Target block/cell, or null for untargeted actions. */
    default BlockPos pos() { return null; }
}
