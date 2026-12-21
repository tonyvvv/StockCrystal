package cpvp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import cpvp.action.Action;
import cpvp.action.Actions.Wait;
import cpvp.api.Engine;
import cpvp.api.InvalidInputException;
import cpvp.core.GameMode;
import cpvp.pattern.GameEvent;
import cpvp.state.GameState;
import java.util.List;

/** Builds requests for tests: obsidian floor at y=0, p0 at (0.5,1,0.5), p1 at (3.5,1,0.5), full kits, p0 to move. */
public final class Fixtures {
    private Fixtures() {}

    public static JsonObject request() {
        JsonObject r = JsonParser.parseString("""
            {"apiVersion": "1.0", "perspective": "p0",
             "limits": {"maxDepth": 2, "maxNodes": 20000, "maxTimeMs": 60000},
             "state": {"players": [], "crystals": [],
               "blocks": {"bounds": {"min": [-12, 0, -12], "max": [12, 6, 12]},
                          "fills": [{"from": [-12, 0, -12], "to": [12, 0, 12], "type": "obsidian"}], "list": []}}}
            """).getAsJsonObject();
        JsonArray players = r.getAsJsonObject("state").getAsJsonArray("players");
        players.add(player("p0", 0.5, 1, 0.5));
        players.add(player("p1", 3.5, 1, 0.5));
        return r;
    }

    public static JsonObject player(String id, double x, double y, double z) {
        JsonObject p = JsonParser.parseString("""
            {"health": 20, "absorption": 0,
             "armor": {"points": 20, "toughness": 12, "protection": 12, "blastProtection": 4, "featherFalling": 4},
             "effects": {"resistance": 0},
             "inventory": {"crystals": 64, "anchors": 8, "glowstone": 8, "pearls": 16, "totems": 3, "gapples": 8, "obsidian": 64},
             "totemEquipped": true, "meleeDamage": 8}
            """).getAsJsonObject();
        p.addProperty("id", id);
        JsonArray pos = new JsonArray();
        pos.add(x); pos.add(y); pos.add(z);
        p.add("pos", pos);
        return p;
    }

    public static JsonObject player(JsonObject request, int i) {
        return request.getAsJsonObject("state").getAsJsonArray("players").get(i).getAsJsonObject();
    }

    public static JsonObject inventory(JsonObject request, int i) { return player(request, i).getAsJsonObject("inventory"); }

    public static void block(JsonObject request, int x, int y, int z, String type) {
        JsonObject b = new JsonObject();
        b.add("pos", xyz(x, y, z));
        b.addProperty("type", type);
        request.getAsJsonObject("state").getAsJsonObject("blocks").getAsJsonArray("list").add(b);
    }

    /** Obsidian ring at feet level around (x,y,z): together with the floor this makes a hole. */
    public static void hole(JsonObject request, int x, int y, int z) {
        block(request, x + 1, y, z, "obsidian");
        block(request, x - 1, y, z, "obsidian");
        block(request, x, y, z + 1, "obsidian");
        block(request, x, y, z - 1, "obsidian");
    }

    public static void crystal(JsonObject request, int x, int y, int z) {
        request.getAsJsonObject("state").getAsJsonArray("crystals").add(xyz(x, y, z));
    }

    public static JsonArray xyz(int x, int y, int z) {
        JsonArray a = new JsonArray();
        a.add(x); a.add(y); a.add(z);
        return a;
    }

    public static GameState state(JsonObject request) {
        try {
            return Engine.parse(request.toString()).state();
        } catch (InvalidInputException e) {
            throw new AssertionError(e);
        }
    }

    /** Lets the other player wait until {@code player} is to move, then applies the action. */
    public static GameState act(GameMode mode, GameState s, int player, Action a, List<GameEvent> events) {
        while (s.actor() != player) s = mode.apply(s, new Wait(), events);
        return mode.apply(s, a, events);
    }

    /** Both players wait until game time reaches {@code tick}. */
    public static GameState waitUntil(GameMode mode, GameState s, int tick, List<GameEvent> events) {
        while (!s.isOver() && s.time() < tick) s = mode.apply(s, new Wait(), events);
        return s;
    }
}
