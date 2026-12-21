package cpvp;

import static cpvp.Fixtures.*;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import cpvp.action.Action;
import cpvp.action.Actions.AttackCrystal;
import cpvp.action.Actions.PlaceCrystal;
import cpvp.api.Engine;
import cpvp.core.GameMode;
import cpvp.pattern.GameEvent;
import cpvp.pattern.PatternDetector;
import java.util.ArrayList;
import java.util.List;
import cpvp.crystal.CrystalMode;
import cpvp.search.Limits;
import cpvp.search.Search;
import cpvp.state.GameState;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class SearchTest {
    private final CrystalMode mode = new CrystalMode();

    private static JsonObject lethal() {
        JsonObject r = request();
        player(r, 1).addProperty("health", 3);
        player(r, 1).addProperty("totemEquipped", false);
        inventory(r, 1).addProperty("totems", 0);
        return r;
    }

    @Test
    public void depthLimitIsRespected() {
        Search.Result res = Search.run(mode, state(request()), 0, new Limits(2, 1_000_000, 60_000), () -> false);
        assertEquals(2, res.depthReached());
        assertEquals("DEPTH", res.stoppedBy());
        assertEquals(2, res.bestScoreByDepth().size());
        for (Search.RootMove m : res.moves()) {
            assertFalse(Double.isNaN(m.score()));
            assertTrue(m.pv().size() >= 1 && m.pv().size() <= 2);
            assertEquals(m.action(), m.pv().get(0));
        }
        for (int i = 1; i < res.moves().size(); i++)
            assertTrue("ranked best first", res.moves().get(i - 1).score() >= res.moves().get(i).score());
    }

    @Test
    public void nodeLimitStopsTheSearchAndKeepsTheLastCompletedDepth() {
        Search.Result res = Search.run(mode, state(request()), 0, new Limits(20, 3_000, 60_000), () -> false);
        assertEquals("NODES", res.stoppedBy());
        assertTrue(res.nodes() <= 3_001);
        assertTrue(res.depthReached() >= 1 && res.depthReached() < 20);
        assertEquals(res.depthReached(), res.bestScoreByDepth().size());

        Search.Result tiny = Search.run(mode, state(request()), 0, new Limits(20, 1, 60_000), () -> false);
        assertEquals(0, tiny.depthReached());
        assertFalse("candidates are still listed, unscored", tiny.moves().isEmpty());
        assertTrue(Double.isNaN(tiny.moves().get(0).score()));
    }

    @Test
    public void timeLimitStopsTheSearch() {
        long start = System.nanoTime();
        Search.Result res = Search.run(mode, state(request()), 0, new Limits(40, Limits.HARD_MAX_NODES, 150), () -> false);
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertEquals("TIME", res.stoppedBy());
        assertTrue("returned after " + ms + " ms", ms < 5_000);
    }

    @Test
    public void findsAForcedKillAndScoresItAsAWin() {
        GameState root = state(lethal());
        Search.Result res = Search.run(mode, root, 0, new Limits(3, 1_000_000, 60_000), () -> false);
        Search.RootMove best = res.moves().get(0);
        assertTrue(best.score() > mode.weights.win - 100);
        assertTrue(best.action() instanceof PlaceCrystal);
        assertTrue(best.pv().get(best.pv().size() - 1) instanceof AttackCrystal);
        GameState s = root;
        for (Action a : best.pv()) s = mode.apply(s, a, null);
        assertFalse(s.players[1].alive);
        assertTrue(s.players[0].alive);
    }

    @Test
    public void depthOneTakesAnImmediateKill() {
        JsonObject r = lethal();
        crystal(r, 2, 1, 0); // p0 can simply hit it
        Search.Result res = Search.run(mode, state(r), 0, new Limits(1, 1_000_000, 60_000), () -> false);
        assertTrue(res.moves().get(0).action() instanceof AttackCrystal);
        assertTrue(res.moves().get(0).score() > mode.weights.win - 100);
    }

    /** Take 1 or 2 from a pile (kept in p0.crystals); whoever takes the last one wins. Solvable by hand, and not Crystal PvP. */
    private static final class Nim implements GameMode {
        record Take(int n) implements Action { public String type() { return "take"; } }

        public String id() { return "nim"; }
        public List<Action> generate(GameState s) {
            List<Action> out = new ArrayList<>();
            if (s.isOver()) return out;
            out.add(new Take(1));
            if (s.players[0].crystals >= 2) out.add(new Take(2));
            return out;
        }
        public GameState apply(GameState in, Action a, List<GameEvent> events) {
            GameState s = in.copy();
            int actor = s.actor();
            s.players[0].crystals -= ((Take) a).n();
            if (s.players[0].crystals == 0) s.players[1 - actor].alive = false;
            s.players[actor].readyTick++;
            s.lastActor = actor;
            return s;
        }
        public String[] factorNames() { return new String[] {"result"}; }
        public double[] factors(GameState s, int persp) {
            return new double[] {!s.isOver() ? 0 : s.players[persp].alive ? 1 : -1};
        }
        public List<PatternDetector> patterns() { return List.of(); }
        public JsonObject describeConfig() { return new JsonObject(); }
    }

    @Test
    public void minimaxSolvesASmallGameExactlyAndReportsExhaustion() {
        GameState root = state(request());
        root.players[0].crystals = 4; // pile of 4: taking 1 leaves a lost pile of 3, taking 2 loses
        Search.Result res = Search.run(new Nim(), root, 0, new Limits(10, 1_000_000, 60_000), () -> false);
        assertEquals("EXHAUSTED", res.stoppedBy());
        assertEquals(4, res.depthReached());
        assertEquals(new Nim.Take(1), res.moves().get(0).action());
        assertEquals(1.0, res.moves().get(0).score(), 0);
        assertEquals(-1.0, res.moves().get(1).score(), 0);

        root.players[0].crystals = 6; // multiples of 3 are lost for the player to move
        res = Search.run(new Nim(), root, 0, new Limits(10, 1_000_000, 60_000), () -> false);
        assertEquals(-1.0, res.moves().get(0).score(), 0);
    }

    @Test
    public void identicalInputsGiveIdenticalOutput() throws Exception {
        JsonObject r = request();
        hole(r, -6, 1, 0);
        crystal(r, 2, 1, 1);
        r.getAsJsonObject("limits").addProperty("maxDepth", 3);
        JsonObject a = Engine.analyze(Engine.parse(r.toString()), () -> false);
        JsonObject b = Engine.analyze(Engine.parse(r.toString()), () -> false);
        a.getAsJsonObject("stats").remove("elapsedMs"); // wall-clock time is the only field allowed to differ
        b.getAsJsonObject("stats").remove("elapsedMs");
        assertEquals(a.toString(), b.toString());

        // also when the node limit cuts the search short
        r.getAsJsonObject("limits").addProperty("maxDepth", 12);
        r.getAsJsonObject("limits").addProperty("maxNodes", 4000);
        a = Engine.analyze(Engine.parse(r.toString()), () -> false);
        b = Engine.analyze(Engine.parse(r.toString()), () -> false);
        assertEquals("NODES", a.getAsJsonObject("stats").get("stoppedBy").getAsString());
        a.getAsJsonObject("stats").remove("elapsedMs");
        b.getAsJsonObject("stats").remove("elapsedMs");
        assertEquals(a.toString(), b.toString());
    }

    @Test
    public void cancelledBeforeStartReturnsUnscoredCandidates() throws Exception {
        JsonObject out = Engine.analyze(Engine.parse(request().toString()), () -> true);
        assertEquals("CANCELLED", out.getAsJsonObject("stats").get("stoppedBy").getAsString());
        assertEquals(0, out.getAsJsonObject("stats").get("depthReached").getAsInt());
        assertFalse(out.getAsJsonObject("uncertainty").get("searchComplete").getAsBoolean());
        JsonObject first = out.getAsJsonArray("candidates").get(0).getAsJsonObject();
        assertTrue(first.get("score").isJsonNull());
        assertTrue(first.get("rank").isJsonNull());
    }

    @Test
    public void cancellationFromAnotherThreadStopsARunningSearch() throws Exception {
        AtomicBoolean cancel = new AtomicBoolean();
        GameState root = state(request());
        CompletableFuture<Search.Result> running = CompletableFuture.supplyAsync(
                () -> Search.run(mode, root, 0, new Limits(40, Limits.HARD_MAX_NODES, 120_000), cancel::get));
        Thread.sleep(300);
        assertFalse("search should still be running", running.isDone());
        cancel.set(true);
        Search.Result res = running.get(5, TimeUnit.SECONDS);
        assertEquals("CANCELLED", res.stoppedBy());
        assertTrue(res.depthReached() >= 1);
    }
}
