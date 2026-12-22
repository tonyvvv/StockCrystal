package cpvp.validate;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import cpvp.action.Action;
import cpvp.action.Actions.AttackCrystal;
import cpvp.action.Actions.DetonateAnchor;
import cpvp.api.Engine;
import cpvp.api.InvalidInputException;
import cpvp.api.Request;
import cpvp.crystal.CrystalMode;
import cpvp.pattern.GameEvent;
import cpvp.state.BlockPos;
import cpvp.state.GameState;
import cpvp.state.PlayerState;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Compares the simulator with a recorded fight (format: docs/RECORDING.md). For every recorded explosion it
 * simulates the blast on the frame before it and compares damage and totem pops with the frame after; for every
 * pearl it compares predicted and recorded flight time. It reports differences; it does not change the engine.
 */
public final class Validator {
    private static final int MAX_LISTED = 200;

    private Validator() {}

    private static final class Stat {
        int checked, mismatches;
        double sumAbs, maxAbs;

        void add(double error, boolean mismatch) {
            checked++;
            if (mismatch) mismatches++;
            sumAbs += Math.abs(error);
            maxAbs = Math.max(maxAbs, Math.abs(error));
        }

        JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("checked", checked);
            o.addProperty("mismatches", mismatches);
            o.addProperty("meanAbsError", checked == 0 ? 0 : sumAbs / checked);
            o.addProperty("maxAbsError", maxAbs);
            return o;
        }
    }

    /** @param damageTolerance allowed health-point difference; @param tickTolerance allowed pearl flight difference */
    public static JsonObject validate(String recordingJson, double damageTolerance, int tickTolerance) throws InvalidInputException {
        JsonObject root;
        try {
            root = JsonParser.parseString(recordingJson).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new InvalidInputException("malformed_json", "", "recording is not a JSON object: " + e.getMessage());
        }
        if (!root.has("recordingVersion") || !root.get("recordingVersion").isJsonPrimitive() || !root.get("recordingVersion").getAsString().startsWith("1."))
            throw new InvalidInputException("unsupported_api_version", "$.recordingVersion", "this validator reads recording version 1.x");
        if (!root.has("frames") || !root.get("frames").isJsonArray() || !root.has("events") || !root.get("events").isJsonArray())
            throw new InvalidInputException("missing_field", "$", "a recording needs 'frames' and 'events' arrays");

        // Frames by tick; a frame without blocks reuses the previous frame's blocks.
        Map<Integer, JsonObject> frames = new HashMap<>();
        JsonElement blocks = null;
        JsonArray fr = root.getAsJsonArray("frames");
        for (int i = 0; i < fr.size(); i++) {
            if (!fr.get(i).isJsonObject() || !isInt(fr.get(i).getAsJsonObject().get("tick")))
                throw new InvalidInputException("invalid_value", "$.frames[" + i + "]", "each frame must be an object with a whole-number tick");
            JsonObject f = fr.get(i).getAsJsonObject().deepCopy();
            if (f.has("blocks")) blocks = f.get("blocks");
            else if (blocks != null) f.add("blocks", blocks);
            frames.put(f.get("tick").getAsInt(), f);
        }

        List<GameEvent> events = new ArrayList<>();
        JsonArray ev = root.getAsJsonArray("events");
        for (int i = 0; i < ev.size(); i++) {
            String path = "$.events[" + i + "]";
            if (!ev.get(i).isJsonObject()) throw new InvalidInputException("invalid_type", path, "expected an object");
            JsonObject e = ev.get(i).getAsJsonObject();
            if (!isInt(e.get("tick")) || !e.has("type") || !e.get("type").isJsonPrimitive())
                throw new InvalidInputException("invalid_value", path, "an event needs a whole-number tick and a type");
            events.add(new GameEvent(e.get("tick").getAsInt(), str(e.get("actor")), e.get("type").getAsString(), pos(e.get("pos"), path)));
        }

        Stat damage = new Stat(), pops = new Stat(), pearls = new Stat();
        JsonArray mismatches = new JsonArray(), skipped = new JsonArray();
        int skippedCount = 0;
        JsonElement options = root.get("options");

        for (int i = 0; i < events.size(); i++) {
            GameEvent e = events.get(i);
            boolean blast = e.type().equals("attack_crystal") || e.type().equals("detonate_anchor");
            if (!blast && !e.type().equals("pearl_land")) continue;
            String skip = null;
            try {
                if (blast) skip = checkBlast(e, events, frames, options, damageTolerance, damage, pops, mismatches);
                else skip = checkPearl(e, i, events, frames, options, tickTolerance, pearls, mismatches);
            } catch (InvalidInputException x) {
                skip = "frame rejected: " + x.getMessage();
            }
            if (skip != null && skippedCount++ < MAX_LISTED) {
                JsonObject s = describe(e);
                s.addProperty("reason", skip);
                skipped.add(s);
            }
        }

        JsonObject out = new JsonObject();
        out.addProperty("recordingVersion", root.get("recordingVersion").getAsString());
        out.addProperty("engineVersion", Engine.ENGINE_VERSION);
        out.addProperty("frames", frames.size());
        out.addProperty("events", events.size());
        JsonObject checks = new JsonObject();
        checks.add("damage", damage.json());
        checks.add("totem_pop", pops.json());
        checks.add("pearl_flight", pearls.json());
        out.add("checks", checks);
        out.addProperty("skippedCount", skippedCount);
        out.add("skipped", skipped);
        out.add("mismatches", mismatches);
        return out;
    }

    /** Returns a reason when the event could not be checked, else null. */
    private static String checkBlast(GameEvent e, List<GameEvent> events, Map<Integer, JsonObject> frames, JsonElement options,
                                     double tolerance, Stat damage, Stat pops, JsonArray mismatches) throws InvalidInputException {
        if (e.pos() == null) return "event has no position";
        JsonObject before = frames.get(e.tick() - 1), after = frames.get(e.tick());
        if (before == null || after == null) return "no frame for the tick before or the tick of the event";
        for (GameEvent o : events)
            if (o != e && o.tick() == e.tick() && (o.type().equals("attack_crystal") || o.type().equals("detonate_anchor")))
                return "several explosions were triggered in this tick";

        Request rq = request(before, options);
        Action action = e.type().equals("attack_crystal") ? new AttackCrystal(e.pos()) : new DetonateAnchor(e.pos());
        List<GameEvent> simulated = new ArrayList<>();
        GameState start = rq.state(), end = rq.mode().apply(start, action, simulated);

        for (int i = 0; i < 2; i++) {
            PlayerState was = start.players[i], now = end.players[i];
            JsonObject recorded = player(after, was.id);
            boolean predictedPop = has(simulated, "totem_pop", was.id), recordedPop = false;
            for (GameEvent o : events) if (o.tick() == e.tick() && o.type().equals("totem_pop") && was.id.equals(o.actor())) recordedPop = true;
            pops.add(predictedPop == recordedPop ? 0 : 1, predictedPop != recordedPop);
            if (predictedPop != recordedPop) mismatches.add(mismatch(e, was.id, "totem_pop", predictedPop ? 1 : 0, recordedPop ? 1 : 0));
            if (predictedPop || recordedPop || recorded == null || !now.alive) continue; // health resets on a pop; no numeric comparison
            double predictedLoss = was.effectiveHealth() - now.effectiveHealth();
            double recordedLoss = was.effectiveHealth() - (num(recorded, "health") + num(recorded, "absorption"));
            boolean bad = Math.abs(predictedLoss - recordedLoss) > tolerance;
            damage.add(predictedLoss - recordedLoss, bad);
            if (bad) mismatches.add(mismatch(e, was.id, "damage", predictedLoss, recordedLoss));
        }
        return null;
    }

    private static String checkPearl(GameEvent land, int index, List<GameEvent> events, Map<Integer, JsonObject> frames, JsonElement options,
                                     int tolerance, Stat pearls, JsonArray mismatches) throws InvalidInputException {
        if (land.pos() == null || land.actor() == null) return "landing has no position or player";
        GameEvent thrown = null;
        for (int j = index - 1; j >= 0 && thrown == null; j--)
            if (events.get(j).type().equals("throw_pearl") && land.actor().equals(events.get(j).actor())) thrown = events.get(j);
        if (thrown == null) return "no throw recorded for this landing";
        JsonObject frame = frames.containsKey(thrown.tick() - 1) ? frames.get(thrown.tick() - 1) : frames.get(thrown.tick());
        if (frame == null) return "no frame at the throw";
        Request rq = request(frame, options);
        PlayerState thrower = null;
        for (PlayerState p : rq.state().players) if (p.id.equals(land.actor())) thrower = p;
        if (thrower == null) return "thrower is not in the frame";
        double dx = land.pos().x() + 0.5 - thrower.x, dy = land.pos().y() - thrower.y, dz = land.pos().z() + 0.5 - thrower.z;
        double speed = ((CrystalMode) rq.mode()).rules.pearlBlocksPerTick;
        int predicted = Math.max(3, (int) Math.ceil(Math.sqrt(dx * dx + dy * dy + dz * dz) / speed));
        int recorded = land.tick() - thrown.tick();
        boolean bad = Math.abs(predicted - recorded) > tolerance;
        pearls.add(predicted - recorded, bad);
        if (bad) mismatches.add(mismatch(land, land.actor(), "pearl_flight_ticks", predicted, recorded));
        return null;
    }

    /** Wraps a frame as an API request so the normal validation and assumptions apply to it. */
    private static Request request(JsonObject frame, JsonElement options) throws InvalidInputException {
        JsonObject rq = new JsonObject();
        rq.addProperty("apiVersion", Engine.API_VERSION);
        JsonArray players = frame.has("players") && frame.get("players").isJsonArray() ? frame.getAsJsonArray("players") : new JsonArray();
        if (players.size() > 0 && players.get(0).isJsonObject() && players.get(0).getAsJsonObject().has("id"))
            rq.add("perspective", players.get(0).getAsJsonObject().get("id"));
        if (options != null) rq.add("options", options);
        rq.add("state", frame);
        return Engine.parse(rq.toString());
    }

    private static boolean has(List<GameEvent> events, String type, String actor) {
        for (GameEvent e : events) if (e.type().equals(type) && actor.equals(e.actor())) return true;
        return false;
    }

    private static JsonObject player(JsonObject frame, String id) {
        for (JsonElement p : frame.getAsJsonArray("players"))
            if (p.isJsonObject() && id.equals(str(p.getAsJsonObject().get("id")))) return p.getAsJsonObject();
        return null;
    }

    private static double num(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : 0;
    }

    private static JsonObject describe(GameEvent e) {
        JsonObject o = new JsonObject();
        o.addProperty("tick", e.tick());
        o.addProperty("type", e.type());
        if (e.pos() != null) {
            JsonArray p = new JsonArray();
            p.add(e.pos().x()); p.add(e.pos().y()); p.add(e.pos().z());
            o.add("pos", p);
        }
        return o;
    }

    private static JsonObject mismatch(GameEvent e, String player, String metric, double predicted, double recorded) {
        JsonObject o = describe(e);
        o.addProperty("player", player);
        o.addProperty("metric", metric);
        o.addProperty("predicted", predicted);
        o.addProperty("recorded", recorded);
        return o;
    }

    private static boolean isInt(JsonElement e) {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return false;
        double v = e.getAsDouble();
        return v == Math.rint(v) && Math.abs(v) < 1e9;
    }

    private static String str(JsonElement e) {
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static BlockPos pos(JsonElement e, String path) throws InvalidInputException {
        if (e == null || e.isJsonNull()) return null;
        if (!e.isJsonArray() || e.getAsJsonArray().size() != 3 || !isInt(e.getAsJsonArray().get(0)) || !isInt(e.getAsJsonArray().get(1)) || !isInt(e.getAsJsonArray().get(2)))
            throw new InvalidInputException("invalid_value", path + ".pos", "expected [x, y, z] whole numbers");
        JsonArray a = e.getAsJsonArray();
        return new BlockPos(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }
}
