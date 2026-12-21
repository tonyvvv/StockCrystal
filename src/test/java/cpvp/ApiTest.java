package cpvp;

import static cpvp.Fixtures.*;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import cpvp.api.Engine;
import cpvp.api.InvalidInputException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.Test;

public class ApiTest {
    private static void rejects(String code, String json) {
        try {
            Engine.analyze(json, () -> false);
            fail("expected " + code);
        } catch (InvalidInputException e) {
            assertEquals(e.getMessage(), code, e.code);
        }
    }

    private static void rejects(String code, String pathPart, Consumer<JsonObject> breakIt) {
        JsonObject r = request();
        breakIt.accept(r);
        try {
            Engine.analyze(r.toString(), () -> false);
            fail("expected " + code);
        } catch (InvalidInputException e) {
            assertEquals(e.getMessage(), code, e.code);
            assertTrue(e.path + " should mention " + pathPart, e.path.contains(pathPart));
        }
    }

    @Test
    public void rejectsTextThatIsNotARequest() {
        rejects("malformed_json", "{\"apiVersion\": ");
        rejects("invalid_type", "");
        rejects("invalid_type", "[1, 2, 3]");
        rejects("invalid_type", "null");
        rejects("missing_field", "{}");
    }

    @Test
    public void rejectsWrongVersionModeAndStructure() {
        rejects("unsupported_api_version", "apiVersion", r -> r.addProperty("apiVersion", "2.0"));
        rejects("unknown_mode", "mode", r -> r.addProperty("mode", "bedwars"));
        rejects("missing_field", "state", r -> r.remove("state"));
        rejects("missing_field", "blocks", r -> r.getAsJsonObject("state").remove("blocks"));
        rejects("missing_field", "perspective", r -> r.remove("perspective"));
        rejects("invalid_value", "perspective", r -> r.addProperty("perspective", "nobody"));
        rejects("unknown_field", "helth", r -> player(r, 0).addProperty("helth", 20));
        rejects("unsupported", "players", r -> r.getAsJsonObject("state").getAsJsonArray("players").add(player("p2", 5.5, 1, 5.5)));
        rejects("invalid_value", "id", r -> player(r, 1).addProperty("id", "p0"));
    }

    @Test
    public void rejectsBadValues() {
        rejects("invalid_value", "health", r -> player(r, 0).addProperty("health", -4));
        rejects("invalid_type", "health", r -> player(r, 0).addProperty("health", Double.NaN)); // NaN is not a JSON number
        rejects("invalid_type", "health", r -> player(r, 0).addProperty("health", "full"));
        rejects("missing_field", "health", r -> player(r, 0).remove("health"));
        rejects("invalid_value", "totems", r -> inventory(r, 0).addProperty("totems", 1.5));
        rejects("invalid_value", "totems", r -> inventory(r, 0).addProperty("totems", -1));
        rejects("invalid_value", "pos", r -> player(r, 0).getAsJsonArray("pos").set(0, new com.google.gson.JsonPrimitive(500)));
        rejects("invalid_value", "list", r -> block(r, 0, 3, 0, "lava"));
        rejects("invalid_value", "list", r -> block(r, 99, 3, 0, "obsidian"));
        rejects("invalid_value", "crystals", r -> crystal(r, 0, 0, 0)); // inside the floor
        rejects("invalid_value", "dimension", r -> r.getAsJsonObject("state").addProperty("dimension", "moon"));
        rejects("perspective_not_to_move", "perspective", r -> player(r, 0).addProperty("busyTicks", 9));
    }

    @Test
    public void rejectsRequestsBeyondResourceBounds() {
        rejects("too_large", "bounds", r -> r.getAsJsonObject("state").getAsJsonObject("blocks").getAsJsonObject("bounds")
                .add("max", xyz(4000, 300, 4000)));
        rejects("invalid_value", "maxDepth", r -> r.getAsJsonObject("limits").addProperty("maxDepth", 0));
        rejects("invalid_value", "maxDepth", r -> r.getAsJsonObject("limits").addProperty("maxDepth", 1000));
        rejects("invalid_value", "maxNodes", r -> r.getAsJsonObject("limits").addProperty("maxNodes", 1e12));
        rejects("invalid_value", "maxTimeMs", r -> r.getAsJsonObject("limits").addProperty("maxTimeMs", -5));
    }

    @Test
    public void rejectsBadOptions() {
        rejects("unknown_field", "rules", r -> r.add("options", JsonParser.parseString("{\"rules\": {\"crystalPowr\": 6}}")));
        rejects("invalid_value", "rules", r -> r.add("options", JsonParser.parseString("{\"rules\": {\"crystalPower\": -1}}")));
        rejects("invalid_value", "rules", r -> r.add("options", JsonParser.parseString("{\"rules\": {\"waitTicks\": 0}}")));
        rejects("invalid_value", "rules", r -> r.add("options", JsonParser.parseString("{\"rules\": {\"difficulty\": \"peaceful\"}}")));
        rejects("invalid_type", "weights", r -> r.add("options", JsonParser.parseString("{\"weights\": {\"health\": \"lots\"}}")));
        rejects("invalid_value", "assumptions", r -> r.add("options", JsonParser.parseString("{\"assumptions\": {\"totems\": -2}}")));
    }

    @Test
    public void resultHasTheDocumentedShape() throws Exception {
        JsonObject r = request();
        r.getAsJsonObject("state").addProperty("tick", 900);
        JsonObject out = JsonParser.parseString(Engine.analyze(r.toString(), () -> false)).getAsJsonObject();
        for (String key : List.of("apiVersion", "engineVersion", "mode", "perspective", "tick", "rootEval", "candidates",
                "observedPatterns", "stats", "uncertainty", "config"))
            assertTrue(key, out.has(key));
        assertEquals("1.0", out.get("apiVersion").getAsString());
        assertEquals(0.0, out.getAsJsonObject("rootEval").get("score").getAsDouble(), 1e-9);
        JsonObject best = out.getAsJsonArray("candidates").get(0).getAsJsonObject();
        assertEquals(1, best.get("rank").getAsInt());
        for (String key : List.of("action", "score", "pv", "pvEndEval", "pvEndsUnsettled", "patterns")) assertTrue(key, best.has(key));
        JsonObject firstStep = best.getAsJsonArray("pv").get(0).getAsJsonObject();
        assertEquals("ticks are reported in snapshot time", 900, firstStep.get("tick").getAsInt());
        assertEquals("p0", firstStep.get("actor").getAsString());
        assertEquals(best.get("action"), firstStep.get("action"));
        for (String key : List.of("depthReached", "nodes", "stoppedBy", "rootActions", "elapsedMs", "limits"))
            assertTrue(key, out.getAsJsonObject("stats").has(key));
        for (String key : List.of("searchComplete", "bestScoreByDepth", "scoreSwingLastDepth", "bestMargin",
                "bestPvEndsUnsettled", "unknownBlocks", "assumedFields"))
            assertTrue(key, out.getAsJsonObject("uncertainty").has(key));
    }

    @Test
    public void optionsOverrideRulesAndAreEchoed() throws Exception {
        JsonObject r = request();
        r.add("options", JsonParser.parseString("{\"rules\": {\"maxCrystalPlacements\": 1, \"difficulty\": \"hard\"}, \"weights\": {\"health\": 2.5}}"));
        JsonObject out = Engine.analyze(Engine.parse(r.toString()), () -> false);
        JsonObject config = out.getAsJsonObject("config");
        assertEquals(1, config.getAsJsonObject("rules").get("maxCrystalPlacements").getAsInt());
        assertEquals("hard", config.getAsJsonObject("rules").get("difficulty").getAsString());
        assertEquals(2.5, config.getAsJsonObject("weights").get("health").getAsDouble(), 1e-9);
        long placements = 0;
        for (var c : out.getAsJsonArray("candidates"))
            if (c.getAsJsonObject().getAsJsonObject("action").get("type").getAsString().equals("place_crystal")) placements++;
        assertEquals(1, placements);
    }

    @Test
    public void missingReplayDataIsAssumedAndReported() throws Exception {
        JsonObject r = request();
        JsonObject p1 = player(r, 1);
        for (String k : List.of("inventory", "armor", "effects", "totemEquipped", "absorption", "meleeDamage")) p1.remove(k);
        r.getAsJsonObject("state").getAsJsonObject("blocks").getAsJsonArray("fills")
                .add(JsonParser.parseString("{\"from\": [8, 0, -12], \"to\": [12, 6, 12], \"type\": \"unknown\"}"));
        JsonObject out = Engine.analyze(Engine.parse(r.toString()), () -> false);
        JsonObject un = out.getAsJsonObject("uncertainty");
        String assumed = un.getAsJsonArray("assumedFields").toString();
        assertTrue(assumed.contains("$.state.players[1].inventory.totems"));
        assertTrue(assumed.contains("$.state.players[1].armor.points"));
        assertTrue(assumed.contains("$.state.players[1].totemEquipped"));
        assertFalse("p0 was fully specified", assumed.contains("players[0]"));
        assertEquals(5 * 7 * 25, un.get("unknownBlocks").getAsInt());
        assertTrue(out.getAsJsonArray("candidates").size() > 0);
    }

    @Test
    public void everyShippedScenarioAnalyzesCleanly() throws Exception {
        List<Path> files;
        try (Stream<Path> s = Files.list(Path.of("scenarios"))) {
            files = s.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
        assertTrue("scenarios present", files.size() >= 5);
        for (Path f : files) {
            JsonObject r = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
            r.add("limits", JsonParser.parseString("{\"maxDepth\": 2, \"maxNodes\": 50000}")); // keep the test quick
            JsonObject out = Engine.analyze(Engine.parse(r.toString()), () -> false);
            assertEquals(f.toString(), 2, out.getAsJsonObject("stats").get("depthReached").getAsInt());
            assertTrue(f.toString(), out.getAsJsonArray("candidates").size() > 1);
        }
    }
}
