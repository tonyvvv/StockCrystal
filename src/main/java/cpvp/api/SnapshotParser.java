package cpvp.api;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import cpvp.core.GameMode;
import cpvp.crystal.CrystalMode;
import cpvp.crystal.Rules;
import cpvp.crystal.Weights;
import cpvp.pattern.GameEvent;
import cpvp.search.Limits;
import cpvp.state.BlockPos;
import cpvp.state.GameState;
import cpvp.state.Pending;
import cpvp.state.PlayerState;
import cpvp.state.World;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Turns request JSON (API v1) into a validated {@link Request}. This is the engine's trust boundary: everything is checked here. */
final class SnapshotParser {
    static final long MAX_WORLD_CELLS = 2_000_000;
    static final int MAX_LIST = 10_000, MAX_COORD = 30_000_000;

    private final List<String> assumed = new ArrayList<>();

    static Request parse(String json) throws InvalidInputException {
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (RuntimeException e) {
            throw new InvalidInputException("malformed_json", "", "not valid JSON: " + e.getMessage());
        }
        return new SnapshotParser().request(root);
    }

    private Request request(JsonElement rootEl) throws InvalidInputException {
        JsonObject root = obj(rootEl, "$");
        knownKeys(root, "$", "apiVersion", "mode", "perspective", "limits", "options", "state", "events");
        String version = str(root, "apiVersion", "$");
        if (!version.equals("1") && !version.startsWith("1."))
            throw new InvalidInputException("unsupported_api_version", "$.apiVersion", "this engine speaks API 1.x, got " + version);

        JsonObject options = root.has("options") ? obj(root.get("options"), "$.options") : new JsonObject();
        knownKeys(options, "$.options", "rules", "weights", "assumptions");
        String modeId = root.has("mode") ? str(root, "mode", "$") : CrystalMode.ID;
        if (!modeId.equals(CrystalMode.ID))
            throw new InvalidInputException("unknown_mode", "$.mode", "unknown mode '" + modeId + "'; available: " + CrystalMode.ID);
        Rules rules = config(options, "rules", Rules.class, -1e9);
        String problem = rules.validate();
        if (problem != null) throw new InvalidInputException("invalid_value", "$.options.rules", problem);
        GameMode mode = new CrystalMode(rules, config(options, "weights", Weights.class, -1e9));
        Assumptions assume = config(options, "assumptions", Assumptions.class, 0);

        JsonObject st = obj(req(root, "state", "$"), "$.state");
        knownKeys(st, "$.state", "tick", "dimension", "players", "blocks", "crystals", "pearls");
        int tick = st.has("tick") ? integer(st.get("tick"), "$.state.tick", 0, Integer.MAX_VALUE / 2) : 0;
        World world = world(obj(req(st, "blocks", "$.state"), "$.state.blocks"));

        JsonArray pl = arr(req(st, "players", "$.state"), "$.state.players");
        if (pl.size() != 2)
            throw new InvalidInputException("unsupported", "$.state.players", "exactly 2 players are supported, got " + pl.size());
        PlayerState a = player(pl.get(0), "$.state.players[0]", world, assume);
        PlayerState b = player(pl.get(1), "$.state.players[1]", world, assume);
        if (a.id.equals(b.id)) throw new InvalidInputException("invalid_value", "$.state.players[1].id", "duplicate player id");
        GameState state = new GameState(world, a, b);
        if (st.has("dimension")) {
            String dim = str(st, "dimension", "$.state");
            if (!dim.equals("overworld") && !dim.equals("nether") && !dim.equals("end"))
                throw new InvalidInputException("invalid_value", "$.state.dimension", "must be overworld, nether or end");
            state.anchorsExplode = !dim.equals("nether");
        }

        if (st.has("crystals")) {
            JsonArray cs = arr(st.get("crystals"), "$.state.crystals");
            for (int i = 0; i < cs.size(); i++) {
                String path = "$.state.crystals[" + i + "]";
                BlockPos c = pos(cs.get(i), path);
                if (!world.inBounds(c.x(), c.y(), c.z()) || world.get(c.x(), c.y(), c.z()) != World.AIR)
                    throw new InvalidInputException("invalid_value", path, "a crystal must be in an air cell inside the world bounds");
                if (!state.crystals.contains(c)) state.crystals.add(c);
            }
            Collections.sort(state.crystals);
        }
        if (st.has("pearls")) {
            JsonArray ps = arr(st.get("pearls"), "$.state.pearls");
            for (int i = 0; i < ps.size(); i++) {
                String path = "$.state.pearls[" + i + "]";
                JsonObject o = obj(ps.get(i), path);
                knownKeys(o, path, "owner", "target", "landTick");
                BlockPos target = pos(req(o, "target", path), path + ".target");
                if (!world.inBounds(target.x(), target.y(), target.z()))
                    throw new InvalidInputException("invalid_value", path + ".target", "outside the world bounds");
                int land = integer(req(o, "landTick", path), path + ".landTick", tick, tick + 100_000);
                state.pending.add(new Pending(Pending.PEARL, playerIndex(state, str(o, "owner", path), path + ".owner"), target, land - tick));
            }
        }

        int perspective = playerIndex(state, str(root, "perspective", "$"), "$.perspective");
        if (state.players[perspective].readyTick > state.players[1 - perspective].readyTick)
            throw new InvalidInputException("perspective_not_to_move", "$.perspective",
                    "the perspective player is busy longer than the opponent; snapshot a tick where they are free to act");
        state.lastActor = 1 - perspective; // readyTick ties go to the perspective player

        List<GameEvent> events = new ArrayList<>();
        if (root.has("events")) {
            JsonArray es = arr(root.get("events"), "$.events");
            for (int i = 0; i < es.size(); i++) {
                String path = "$.events[" + i + "]";
                JsonObject o = obj(es.get(i), path);
                knownKeys(o, path, "tick", "actor", "type", "pos");
                boolean hasPos = o.has("pos") && !o.get("pos").isJsonNull();
                events.add(new GameEvent(integer(req(o, "tick", path), path + ".tick", 0, Integer.MAX_VALUE / 2),
                        o.has("actor") && !o.get("actor").isJsonNull() ? str(o, "actor", path) : null,
                        str(o, "type", path), hasPos ? pos(o.get("pos"), path + ".pos") : null));
            }
            for (int i = 1; i < events.size(); i++)
                if (events.get(i).tick() < events.get(i - 1).tick())
                    throw new InvalidInputException("invalid_value", "$.events[" + i + "].tick", "events must be ordered by tick");
        }
        return new Request(mode, state, perspective, tick, limits(root), events, assumed);
    }

    private Limits limits(JsonObject root) throws InvalidInputException {
        Limits d = Limits.DEFAULT;
        if (!root.has("limits")) return d;
        JsonObject o = obj(root.get("limits"), "$.limits");
        knownKeys(o, "$.limits", "maxDepth", "maxNodes", "maxTimeMs");
        return new Limits(
                o.has("maxDepth") ? integer(o.get("maxDepth"), "$.limits.maxDepth", 1, Limits.HARD_MAX_DEPTH) : d.maxDepth(),
                o.has("maxNodes") ? integer(o.get("maxNodes"), "$.limits.maxNodes", 1, Limits.HARD_MAX_NODES) : d.maxNodes(),
                o.has("maxTimeMs") ? integer(o.get("maxTimeMs"), "$.limits.maxTimeMs", 1, Limits.HARD_MAX_TIME_MS) : d.maxTimeMs());
    }

    private World world(JsonObject o) throws InvalidInputException {
        String path = "$.state.blocks";
        knownKeys(o, path, "bounds", "default", "outside", "fills", "list");
        JsonObject bounds = obj(req(o, "bounds", path), path + ".bounds");
        knownKeys(bounds, path + ".bounds", "min", "max");
        BlockPos min = pos(req(bounds, "min", path + ".bounds"), path + ".bounds.min");
        BlockPos max = pos(req(bounds, "max", path + ".bounds"), path + ".bounds.max");
        long sx = (long) max.x() - min.x() + 1, sy = (long) max.y() - min.y() + 1, sz = (long) max.z() - min.z() + 1;
        if (sx < 1 || sy < 1 || sz < 1) throw new InvalidInputException("invalid_value", path + ".bounds", "max must not be below min");
        if (sx * sy * sz > MAX_WORLD_CELLS)
            throw new InvalidInputException("too_large", path + ".bounds", "world volume " + sx * sy * sz + " exceeds " + MAX_WORLD_CELLS + " cells");
        byte[] cells = new byte[(int) (sx * sy * sz)];
        Arrays.fill(cells, o.has("default") ? blockType(o, "default", path) : World.AIR);
        World w = new World(min.x(), min.y(), min.z(), (int) sx, (int) sy, (int) sz,
                o.has("outside") ? blockType(o, "outside", path) : World.UNKNOWN, cells);

        if (o.has("fills")) {
            JsonArray fills = arr(o.get("fills"), path + ".fills");
            for (int i = 0; i < fills.size(); i++) {
                String p = path + ".fills[" + i + "]";
                JsonObject f = obj(fills.get(i), p);
                knownKeys(f, p, "from", "to", "type");
                BlockPos from = pos(req(f, "from", p), p + ".from"), to = pos(req(f, "to", p), p + ".to");
                byte type = blockType(f, "type", p);
                if (from.x() > to.x() || from.y() > to.y() || from.z() > to.z() || !w.inBounds(from.x(), from.y(), from.z()) || !w.inBounds(to.x(), to.y(), to.z()))
                    throw new InvalidInputException("invalid_value", p, "fill must satisfy from <= to and lie inside the bounds");
                for (int x = from.x(); x <= to.x(); x++)
                    for (int y = from.y(); y <= to.y(); y++)
                        for (int z = from.z(); z <= to.z(); z++) cells[w.index(x, y, z)] = type;
            }
        }
        if (o.has("list")) {
            JsonArray list = arr(o.get("list"), path + ".list");
            for (int i = 0; i < list.size(); i++) {
                String p = path + ".list[" + i + "]";
                JsonObject e = obj(list.get(i), p);
                knownKeys(e, p, "pos", "type");
                BlockPos at = pos(req(e, "pos", p), p + ".pos");
                if (!w.inBounds(at.x(), at.y(), at.z())) throw new InvalidInputException("invalid_value", p + ".pos", "outside the world bounds");
                cells[w.index(at.x(), at.y(), at.z())] = blockType(e, "type", p);
            }
        }
        return w;
    }

    private PlayerState player(JsonElement el, String path, World w, Assumptions d) throws InvalidInputException {
        JsonObject o = obj(el, path);
        knownKeys(o, path, "id", "pos", "health", "absorption", "armor", "effects", "inventory", "totemEquipped",
                "meleeDamage", "busyTicks", "pearlCooldownTicks");
        PlayerState p = new PlayerState();
        p.id = str(o, "id", path);
        if (p.id.isEmpty()) throw new InvalidInputException("invalid_value", path + ".id", "must not be empty");
        JsonArray v = arr(req(o, "pos", path), path + ".pos");
        if (v.size() != 3) throw new InvalidInputException("invalid_value", path + ".pos", "expected [x, y, z]");
        p.x = num(v.get(0), path + ".pos[0]", -MAX_COORD, MAX_COORD);
        p.y = num(v.get(1), path + ".pos[1]", -MAX_COORD, MAX_COORD);
        p.z = num(v.get(2), path + ".pos[2]", -MAX_COORD, MAX_COORD);
        BlockPos feet = BlockPos.of(p.x, p.y, p.z);
        if (!w.inBounds(feet.x(), feet.y(), feet.z())) throw new InvalidInputException("invalid_value", path + ".pos", "player is outside the world bounds");
        p.health = num(req(o, "health", path), path + ".health", 0, 1024);
        if (p.health <= 0) throw new InvalidInputException("invalid_value", path + ".health", "must be above 0: both players must be alive");
        p.absorption = optNum(o, "absorption", path, 0, 1024, d.absorption);

        JsonObject armor = sub(o, "armor", path, "points", "toughness", "protection", "blastProtection", "featherFalling");
        p.armor = optNum(armor, "points", path + ".armor", 0, 30, d.armor);
        p.toughness = optNum(armor, "toughness", path + ".armor", 0, 20, d.toughness);
        p.protection = (int) optInt(armor, "protection", path + ".armor", 0, 100, d.protection);
        p.blastProtection = (int) optInt(armor, "blastProtection", path + ".armor", 0, 100, d.blastProtection);
        p.featherFalling = (int) optInt(armor, "featherFalling", path + ".armor", 0, 100, d.featherFalling);
        p.resistance = (int) optInt(sub(o, "effects", path, "resistance"), "resistance", path + ".effects", 0, 255, d.resistance);

        JsonObject inv = sub(o, "inventory", path, "crystals", "anchors", "glowstone", "pearls", "totems", "gapples", "obsidian");
        String ip = path + ".inventory";
        p.crystals = (int) optInt(inv, "crystals", ip, 0, 100_000, d.crystals);
        p.anchors = (int) optInt(inv, "anchors", ip, 0, 100_000, d.anchors);
        p.glowstone = (int) optInt(inv, "glowstone", ip, 0, 100_000, d.glowstone);
        p.pearls = (int) optInt(inv, "pearls", ip, 0, 100_000, d.pearls);
        p.totems = (int) optInt(inv, "totems", ip, 0, 100_000, d.totems);
        p.gapples = (int) optInt(inv, "gapples", ip, 0, 100_000, d.gapples);
        p.obsidian = (int) optInt(inv, "obsidian", ip, 0, 100_000, d.obsidian);

        if (o.has("totemEquipped") && !o.get("totemEquipped").isJsonNull()) {
            JsonElement t = o.get("totemEquipped");
            if (!t.isJsonPrimitive() || !t.getAsJsonPrimitive().isBoolean())
                throw new InvalidInputException("invalid_type", path + ".totemEquipped", "expected true or false");
            p.totemEquipped = t.getAsBoolean();
        } else {
            assumed.add(path + ".totemEquipped");
            p.totemEquipped = d.totemEquipped;
        }
        if (p.totems == 0) p.totemEquipped = false;
        p.meleeDamage = optNum(o, "meleeDamage", path, 0, 1000, d.meleeDamage);
        p.readyTick = (int) optIntQuiet(o, "busyTicks", path, 0, 100_000);
        p.pearlReadyTick = (int) optIntQuiet(o, "pearlCooldownTicks", path, 0, 100_000);
        return p;
    }

    // ---- small typed accessors; every failure names the JSON path ----

    /** Reads an optional settings object onto a class's defaults, rejecting unknown or badly typed keys. */
    private static <T> T config(JsonObject options, String key, Class<T> type, double min) throws InvalidInputException {
        String path = "$.options." + key;
        JsonObject o = options.has(key) ? obj(options.get(key), path) : new JsonObject();
        List<String> names = new ArrayList<>();
        for (Field f : type.getFields()) names.add(f.getName());
        knownKeys(o, path, names.toArray(new String[0]));
        for (String k : o.keySet()) {
            JsonElement e = o.get(k);
            if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) num(e, path + "." + k, min, 1e9);
        }
        try {
            return new Gson().fromJson(o, type);
        } catch (RuntimeException e) {
            throw new InvalidInputException("invalid_type", path, "wrong value type: " + e.getMessage());
        }
    }

    private JsonObject sub(JsonObject o, String key, String path, String... allowed) throws InvalidInputException {
        if (!o.has(key) || o.get(key).isJsonNull()) return new JsonObject();
        JsonObject s = obj(o.get(key), path + "." + key);
        knownKeys(s, path + "." + key, allowed);
        return s;
    }

    private double optNum(JsonObject o, String key, String path, double min, double max, double fallback) throws InvalidInputException {
        if (o.has(key) && !o.get(key).isJsonNull()) return num(o.get(key), path + "." + key, min, max);
        assumed.add(path + "." + key);
        return fallback;
    }

    private long optInt(JsonObject o, String key, String path, long min, long max, long fallback) throws InvalidInputException {
        if (o.has(key) && !o.get(key).isJsonNull()) return integer(o.get(key), path + "." + key, min, max);
        assumed.add(path + "." + key);
        return fallback;
    }

    /** Optional integer whose absence simply means 0 (not an assumption worth reporting). */
    private static long optIntQuiet(JsonObject o, String key, String path, long min, long max) throws InvalidInputException {
        return o.has(key) && !o.get(key).isJsonNull() ? integer(o.get(key), path + "." + key, min, max) : 0;
    }

    private static int playerIndex(GameState s, String id, String path) throws InvalidInputException {
        for (int i = 0; i < 2; i++) if (s.players[i].id.equals(id)) return i;
        throw new InvalidInputException("invalid_value", path, "no player with id '" + id + "'");
    }

    private static byte blockType(JsonObject o, String key, String path) throws InvalidInputException {
        String name = str(o, key, path);
        byte t = World.typeOf(name);
        if (t < 0) throw new InvalidInputException("invalid_value", path + "." + key, "unknown block type '" + name + "'; known: " + String.join(", ", World.NAMES));
        return t;
    }

    private static void knownKeys(JsonObject o, String path, String... allowed) throws InvalidInputException {
        List<String> ok = Arrays.asList(allowed);
        for (String k : o.keySet())
            if (!ok.contains(k)) throw new InvalidInputException("unknown_field", path + "." + k, "unknown field; allowed: " + String.join(", ", allowed));
    }

    private static JsonElement req(JsonObject o, String key, String path) throws InvalidInputException {
        if (!o.has(key) || o.get(key).isJsonNull()) throw new InvalidInputException("missing_field", path + "." + key, "required field is missing");
        return o.get(key);
    }

    private static JsonObject obj(JsonElement e, String path) throws InvalidInputException {
        if (e == null || !e.isJsonObject()) throw new InvalidInputException("invalid_type", path, "expected an object");
        return e.getAsJsonObject();
    }

    private static JsonArray arr(JsonElement e, String path) throws InvalidInputException {
        if (!e.isJsonArray()) throw new InvalidInputException("invalid_type", path, "expected an array");
        if (e.getAsJsonArray().size() > MAX_LIST) throw new InvalidInputException("too_large", path, "more than " + MAX_LIST + " entries");
        return e.getAsJsonArray();
    }

    private static String str(JsonObject o, String key, String path) throws InvalidInputException {
        JsonElement e = req(o, key, path);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) throw new InvalidInputException("invalid_type", path + "." + key, "expected a string");
        return e.getAsString();
    }

    private static double num(JsonElement e, String path, double min, double max) throws InvalidInputException {
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) throw new InvalidInputException("invalid_type", path, "expected a number");
        double v;
        try { v = e.getAsDouble(); } catch (NumberFormatException x) { v = Double.NaN; }
        if (!(v >= min && v <= max)) throw new InvalidInputException("invalid_value", path, "must be a finite number between " + min + " and " + max);
        return v;
    }

    private static long integer(JsonElement e, String path, long min, long max) throws InvalidInputException {
        double v = num(e, path, min, max);
        if (v != Math.rint(v)) throw new InvalidInputException("invalid_value", path, "must be a whole number");
        return (long) v;
    }

    private static int integer(JsonElement e, String path, int min, int max) throws InvalidInputException {
        return (int) integer(e, path, (long) min, (long) max);
    }

    private static BlockPos pos(JsonElement e, String path) throws InvalidInputException {
        JsonArray a = arr(e, path);
        if (a.size() != 3) throw new InvalidInputException("invalid_value", path, "expected [x, y, z]");
        return new BlockPos(integer(a.get(0), path + "[0]", -MAX_COORD, MAX_COORD), integer(a.get(1), path + "[1]", -MAX_COORD, MAX_COORD),
                integer(a.get(2), path + "[2]", -MAX_COORD, MAX_COORD));
    }
}
