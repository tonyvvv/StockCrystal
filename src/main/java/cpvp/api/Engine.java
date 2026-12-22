package cpvp.api;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import cpvp.action.Action;
import cpvp.core.GameMode;
import cpvp.pattern.GameEvent;
import cpvp.pattern.PatternDetector;
import cpvp.pattern.PatternMatch;
import cpvp.search.Search;
import cpvp.state.BlockPos;
import cpvp.state.GameState;
import cpvp.state.World;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Public entry point. JSON in, JSON out (schema: docs/API.md). Produces raw analysis only: ranked actions,
 * scores, lines and uncertainty signals. It never labels a move as good or bad; that belongs to a later layer.
 * Stateless and safe to call from several threads at once.
 */
public final class Engine {
    public static final String API_VERSION = "1.0";
    public static final String ENGINE_VERSION = "0.2.0";

    private Engine() {}

    /** Analyzes a request. {@code cancel} is polled during search; return true from it to stop early. */
    public static String analyze(String requestJson, BooleanSupplier cancel) throws InvalidInputException {
        return new GsonBuilder().setPrettyPrinting().serializeNulls().serializeSpecialFloatingPointValues().create()
                .toJson(analyze(SnapshotParser.parse(requestJson), cancel));
    }

    public static Request parse(String requestJson) throws InvalidInputException {
        return SnapshotParser.parse(requestJson);
    }

    public static JsonObject analyze(Request rq, BooleanSupplier cancel) {
        GameMode mode = rq.mode();
        GameState root = rq.state();
        long start = System.nanoTime();
        Search.Result res = Search.run(mode, root, rq.perspective(), rq.limits(), cancel);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        JsonObject out = new JsonObject();
        out.addProperty("apiVersion", API_VERSION);
        out.addProperty("engineVersion", ENGINE_VERSION);
        out.addProperty("mode", mode.id());
        out.addProperty("perspective", root.players[rq.perspective()].id);
        out.addProperty("tick", rq.tick());
        out.add("rootEval", eval(mode, root, rq.perspective()));

        boolean scored = res.depthReached() > 0;
        boolean pvUnsettled = false;
        JsonArray candidates = new JsonArray();
        for (int i = 0; i < res.moves().size(); i++) {
            Search.RootMove m = res.moves().get(i);
            JsonObject c = new JsonObject();
            c.addProperty("rank", scored ? i + 1 : null);
            c.add("action", action(m.action()));
            c.addProperty("score", scored ? m.score() : null);

            // Replay the line to recover its events, timing and final position.
            List<GameEvent> events = new ArrayList<>();
            JsonArray pv = new JsonArray();
            GameState s = root;
            for (Action a : m.pv()) {
                JsonObject step = new JsonObject();
                step.addProperty("tick", rq.tick() + s.time());
                step.addProperty("actor", s.players[s.actor()].id);
                step.add("action", action(a));
                pv.add(step);
                s = mode.apply(s, a, events);
            }
            c.add("pv", pv);
            c.add("pvEndEval", eval(mode, s, rq.perspective()));
            boolean unsettled = !s.isOver() && (!s.crystals.isEmpty() || !s.pending.isEmpty());
            c.addProperty("pvEndsUnsettled", unsettled);
            if (i == 0) pvUnsettled = unsettled;
            c.add("patterns", patterns(mode, events, s.world, rq.tick(), null));
            candidates.add(c);
        }
        out.add("candidates", candidates);
        out.add("observedPatterns", patterns(mode, rq.events(), root.world, 0, "geometry_from_snapshot_world"));

        JsonObject stats = new JsonObject();
        stats.addProperty("depthReached", res.depthReached());
        stats.addProperty("nodes", res.nodes());
        stats.addProperty("stoppedBy", res.stoppedBy());
        stats.addProperty("rootActions", res.moves().size());
        stats.addProperty("elapsedMs", elapsedMs);
        JsonObject lim = new JsonObject();
        lim.addProperty("maxDepth", rq.limits().maxDepth());
        lim.addProperty("maxNodes", rq.limits().maxNodes());
        lim.addProperty("maxTimeMs", rq.limits().maxTimeMs());
        stats.add("limits", lim);
        out.add("stats", stats);

        JsonObject un = new JsonObject();
        un.addProperty("searchComplete", res.stoppedBy().equals("DEPTH") || res.stoppedBy().equals("EXHAUSTED"));
        List<Double> h = res.bestScoreByDepth();
        JsonArray hist = new JsonArray();
        for (double d : h) hist.add(d);
        un.add("bestScoreByDepth", hist);
        un.addProperty("scoreSwingLastDepth", h.size() >= 2 ? Math.abs(h.get(h.size() - 1) - h.get(h.size() - 2)) : null);
        un.addProperty("bestMargin", scored && res.moves().size() >= 2 ? res.moves().get(0).score() - res.moves().get(1).score() : null);
        un.addProperty("bestPvEndsUnsettled", pvUnsettled);
        un.addProperty("unknownBlocks", root.world.unknownCount());
        JsonArray assumed = new JsonArray();
        for (String a : rq.assumedFields()) assumed.add(a);
        un.add("assumedFields", assumed);
        out.add("uncertainty", un);
        out.add("config", mode.describeConfig());
        return out;
    }

    private static JsonObject eval(GameMode mode, GameState s, int persp) {
        JsonObject o = new JsonObject(), factors = new JsonObject();
        double[] f = mode.factors(s, persp);
        double sum = 0;
        for (int i = 0; i < f.length; i++) {
            factors.addProperty(mode.factorNames()[i], f[i]);
            sum += f[i];
        }
        o.addProperty("score", sum);
        o.add("factors", factors);
        return o;
    }

    private static JsonObject action(Action a) {
        JsonObject o = new JsonObject();
        o.addProperty("type", a.type());
        if (a.pos() != null) o.add("pos", pos(a.pos()));
        return o;
    }

    private static JsonArray pos(BlockPos p) {
        JsonArray a = new JsonArray();
        a.add(p.x()); a.add(p.y()); a.add(p.z());
        return a;
    }

    /** tickOffset converts simulator ticks (relative) to absolute; replay events are already absolute. */
    private static JsonArray patterns(GameMode mode, List<GameEvent> events, World world, int tickOffset, String extraNote) {
        JsonArray out = new JsonArray();
        for (PatternDetector d : mode.patterns())
            for (PatternMatch m : d.detect(events, world)) {
                JsonObject o = new JsonObject();
                o.addProperty("id", m.id());
                o.addProperty("confidence", m.confidence());
                JsonObject parts = new JsonObject();
                for (Map.Entry<String, Double> e : m.components().entrySet()) parts.addProperty(e.getKey(), e.getValue());
                o.add("components", parts);
                JsonArray seq = new JsonArray();
                for (GameEvent e : m.sequence()) {
                    JsonObject ev = new JsonObject();
                    ev.addProperty("tick", e.tick() + tickOffset);
                    ev.addProperty("actor", e.actor());
                    ev.addProperty("type", e.type());
                    if (e.pos() != null) ev.add("pos", pos(e.pos()));
                    seq.add(ev);
                }
                o.add("sequence", seq);
                JsonArray notes = new JsonArray();
                for (String n : m.notes()) notes.add(n);
                if (extraNote != null) notes.add(extraNote);
                o.add("notes", notes);
                out.add(o);
            }
        return out;
    }
}
