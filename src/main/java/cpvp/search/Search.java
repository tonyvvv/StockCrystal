package cpvp.search;

import cpvp.action.Action;
import cpvp.core.GameMode;
import cpvp.state.GameState;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Iterative-deepening minimax with alpha-beta pruning below the root. Every root action is searched with a full
 * window, so all reported scores are exact minimax values for the reached depth, not bounds.
 * Depth counts actions by either player. Results come from the last fully completed depth only, which makes the
 * output a pure function of (state, mode config, depth/node limits); time limits and cancellation depend on the clock.
 */
public final class Search {
    public record RootMove(Action action, double score, List<Action> pv) {}

    /** stoppedBy: DEPTH, EXHAUSTED (whole tree searched), NODES, TIME or CANCELLED. */
    public record Result(List<RootMove> moves, int depthReached, long nodes, String stoppedBy, List<Double> bestScoreByDepth) {}

    private final GameMode mode;
    private final int persp;
    private final Limits limits;
    private final BooleanSupplier cancel;
    private final long deadline;
    private long nodes;
    private String stop;
    private boolean hitHorizon;

    private Search(GameMode mode, int persp, Limits limits, BooleanSupplier cancel) {
        this.mode = mode; this.persp = persp; this.limits = limits; this.cancel = cancel;
        this.deadline = System.nanoTime() + limits.maxTimeMs() * 1_000_000L;
    }

    /** {@code root.actor()} must be {@code perspective}. With depth 0 completed (immediate stop), moves are unscored (NaN) in generator order. */
    public static Result run(GameMode mode, GameState root, int perspective, Limits limits, BooleanSupplier cancel) {
        return new Search(mode, perspective, limits, cancel).run(root);
    }

    private Result run(GameState root) {
        if (!root.isOver() && root.actor() != persp) throw new IllegalArgumentException("the perspective player must be the one to move");
        List<Action> actions = mode.generate(root);
        List<RootMove> best = new ArrayList<>();
        for (Action a : actions) best.add(new RootMove(a, Double.NaN, List.of(a)));
        List<Double> history = new ArrayList<>();
        int reached = 0;
        String stoppedBy = "DEPTH";
        if (cancel.getAsBoolean()) stop = "CANCELLED";

        for (int depth = 1; depth <= limits.maxDepth() && stop == null && !best.isEmpty(); depth++) {
            hitHorizon = false;
            List<RootMove> iter = new ArrayList<>();
            for (RootMove prev : best) { // previous ranking = move ordering
                List<Action> pv = new ArrayList<>();
                double score = minimax(mode.apply(root, prev.action, null), depth - 1, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, pv);
                if (stop != null) break;
                pv.add(0, prev.action);
                iter.add(new RootMove(prev.action, score, pv));
            }
            if (stop != null) break;
            iter.sort((x, y) -> Double.compare(y.score, x.score)); // stable: ties keep the previous order
            best = iter;
            reached = depth;
            history.add(best.get(0).score);
            if (!hitHorizon) { stoppedBy = "EXHAUSTED"; break; }
        }
        if (stop != null) stoppedBy = stop;
        return new Result(best, reached, nodes, stoppedBy, history);
    }

    private double minimax(GameState s, int depth, double alpha, double beta, List<Action> pv) {
        if (++nodes > limits.maxNodes()) { stop = "NODES"; return 0; }
        if ((nodes & 63) == 0) {
            if (cancel.getAsBoolean()) { stop = "CANCELLED"; return 0; }
            if (System.nanoTime() > deadline) { stop = "TIME"; return 0; }
        }
        if (s.isOver()) return mode.score(s, persp);
        if (depth == 0) { hitHorizon = true; return mode.score(s, persp); }

        boolean max = s.actor() == persp;
        double best = max ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        for (Action a : mode.generate(s)) {
            List<Action> childPv = new ArrayList<>();
            double v = minimax(mode.apply(s, a, null), depth - 1, alpha, beta, childPv);
            if (stop != null) return 0;
            if (max ? v > best : v < best) {
                best = v;
                pv.clear();
                pv.add(a);
                pv.addAll(childPv);
            }
            if (max) alpha = Math.max(alpha, best); else beta = Math.min(beta, best);
            if (alpha >= beta) break;
        }
        return best;
    }
}
