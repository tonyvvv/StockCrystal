package cpvp.state;

import java.util.ArrayList;
import java.util.List;

/**
 * Snapshot of everything the engine models. Two players (index 0 and 1).
 * Time model: each player has a readyTick; whoever is ready first acts next. This turns simultaneous
 * real-time play into a deterministic sequence of timed actions.
 */
public final class GameState {
    public World world;
    public final PlayerState[] players;
    public final List<BlockPos> crystals;  // cell each crystal occupies, kept sorted
    public final List<Pending> pending;    // kept in insertion order
    public int lastActor;                  // breaks readyTick ties: the player who did not act last goes first
    public boolean anchorsExplode = true;  // false in the Nether

    public GameState(World world, PlayerState a, PlayerState b) {
        this.world = world;
        this.players = new PlayerState[] {a, b};
        this.crystals = new ArrayList<>();
        this.pending = new ArrayList<>();
        this.lastActor = 1;
    }

    private GameState(GameState o) {
        world = o.world;
        players = new PlayerState[] {o.players[0].clone(), o.players[1].clone()};
        crystals = new ArrayList<>(o.crystals);
        pending = new ArrayList<>(o.pending);
        lastActor = o.lastActor;
        anchorsExplode = o.anchorsExplode;
    }

    public GameState copy() { return new GameState(this); }

    public boolean isOver() { return !players[0].alive || !players[1].alive; }

    /** Index of the player who acts next. */
    public int actor() {
        int a = players[0].readyTick, b = players[1].readyTick;
        return a < b ? 0 : b < a ? 1 : 1 - lastActor;
    }

    /** Current game time: the tick at which the next action happens. */
    public int time() { return players[actor()].readyTick; }
}
