package cpvp;

import static cpvp.Fixtures.*;
import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import cpvp.action.Actions.AttackCrystal;
import cpvp.api.InvalidInputException;
import cpvp.crystal.CrystalMode;
import cpvp.state.BlockPos;
import cpvp.state.GameState;
import cpvp.validate.Validator;
import org.junit.Test;

public class ValidatorTest {
    private final CrystalMode mode = new CrystalMode();

    private static JsonObject event(int tick, String actor, String type, int x, int y, int z) {
        JsonObject e = new JsonObject();
        e.addProperty("tick", tick);
        e.addProperty("actor", actor);
        e.addProperty("type", type);
        e.add("pos", xyz(x, y, z));
        return e;
    }

    /** Two frames around a crystal blast at tick 101, with the "recorded" result taken from the simulator itself. */
    private JsonObject blastRecording(double p1Health) {
        JsonObject r = request();
        crystal(r, 2, 1, 0);
        player(r, 1).addProperty("health", p1Health);
        GameState after = mode.apply(state(r), new AttackCrystal(new BlockPos(2, 1, 0)), null);

        JsonObject before = r.getAsJsonObject("state").deepCopy();
        before.addProperty("tick", 100);
        JsonObject result = before.deepCopy();
        result.addProperty("tick", 101);
        result.remove("blocks"); // unchanged blocks are not repeated
        result.add("crystals", new JsonArray());
        for (int i = 0; i < 2; i++) {
            JsonObject p = result.getAsJsonArray("players").get(i).getAsJsonObject();
            p.addProperty("health", after.players[i].health);
            p.addProperty("absorption", after.players[i].absorption);
        }
        JsonObject rec = new JsonObject();
        rec.addProperty("recordingVersion", "1.0");
        JsonArray frames = new JsonArray();
        frames.add(before);
        frames.add(result);
        rec.add("frames", frames);
        JsonArray events = new JsonArray();
        events.add(event(101, "p0", "attack_crystal", 2, 1, 0));
        rec.add("events", events);
        return rec;
    }

    private static JsonObject check(JsonObject out, String name) {
        return out.getAsJsonObject("checks").getAsJsonObject(name);
    }

    @Test
    public void aRecordingThatMatchesTheSimulatorHasNoMismatches() throws Exception {
        JsonObject out = Validator.validate(blastRecording(20).toString(), 0.5, 2);
        assertEquals(2, check(out, "damage").get("checked").getAsInt());
        assertEquals(0, check(out, "damage").get("mismatches").getAsInt());
        assertEquals(0, check(out, "totem_pop").get("mismatches").getAsInt());
        assertEquals(0, out.getAsJsonArray("mismatches").size());
        assertEquals(0, out.get("skippedCount").getAsInt());
    }

    @Test
    public void aDamageDifferenceBeyondToleranceIsReportedWithBothValues() throws Exception {
        JsonObject rec = blastRecording(20);
        JsonObject p1 = rec.getAsJsonArray("frames").get(1).getAsJsonObject().getAsJsonArray("players").get(1).getAsJsonObject();
        double simulated = p1.get("health").getAsDouble();
        p1.addProperty("health", simulated - 3); // the game dealt 3 more than the model predicts
        JsonObject out = Validator.validate(rec.toString(), 0.5, 2);
        assertEquals(1, check(out, "damage").get("mismatches").getAsInt());
        assertEquals(3.0, check(out, "damage").get("maxAbsError").getAsDouble(), 1e-9);
        JsonObject m = out.getAsJsonArray("mismatches").get(0).getAsJsonObject();
        assertEquals("p1", m.get("player").getAsString());
        assertEquals("damage", m.get("metric").getAsString());
        assertEquals(101, m.get("tick").getAsInt());
        assertEquals(3.0, m.get("recorded").getAsDouble() - m.get("predicted").getAsDouble(), 1e-9);
        assertEquals("inside tolerance is fine", 0, check(Validator.validate(rec.toString(), 5, 2), "damage").get("mismatches").getAsInt());
    }

    @Test
    public void totemPopsAreComparedWithRecordedPopEvents() throws Exception {
        JsonObject rec = blastRecording(3); // the simulator pops p1's totem here
        JsonObject out = Validator.validate(rec.toString(), 0.5, 2);
        assertEquals("no pop was recorded", 1, check(out, "totem_pop").get("mismatches").getAsInt());
        assertEquals("totem_pop", out.getAsJsonArray("mismatches").get(0).getAsJsonObject().get("metric").getAsString());

        JsonObject pop = new JsonObject();
        pop.addProperty("tick", 101);
        pop.addProperty("actor", "p1");
        pop.addProperty("type", "totem_pop");
        rec.getAsJsonArray("events").add(pop);
        out = Validator.validate(rec.toString(), 0.5, 2);
        assertEquals(0, check(out, "totem_pop").get("mismatches").getAsInt());
        assertEquals("health is not compared across a pop", 1, check(out, "damage").get("checked").getAsInt());
    }

    @Test
    public void pearlFlightTimeIsCompared() throws Exception {
        JsonObject rec = blastRecording(20);
        rec.getAsJsonArray("events").add(event(101, "p0", "throw_pearl", -6, 1, 0));
        rec.getAsJsonArray("events").add(event(106, "p0", "pearl_land", -6, 1, 0)); // 6 blocks at 1.2/tick = 5 ticks
        JsonObject out = Validator.validate(rec.toString(), 0.5, 2);
        assertEquals(1, check(out, "pearl_flight").get("checked").getAsInt());
        assertEquals(0, check(out, "pearl_flight").get("mismatches").getAsInt());

        rec.getAsJsonArray("events").get(2).getAsJsonObject().addProperty("tick", 125);
        out = Validator.validate(rec.toString(), 0.5, 2);
        assertEquals(1, check(out, "pearl_flight").get("mismatches").getAsInt());
    }

    @Test
    public void eventsThatCannotBeCheckedAreSkippedWithAReason() throws Exception {
        JsonObject rec = blastRecording(20);
        rec.getAsJsonArray("events").add(event(500, "p0", "detonate_anchor", 2, 1, 0)); // no frames there
        rec.getAsJsonArray("events").add(event(500, "p0", "pearl_land", 2, 1, 0));      // no throw
        JsonObject out = Validator.validate(rec.toString(), 0.5, 2);
        assertEquals(2, out.get("skippedCount").getAsInt());
        assertTrue(out.getAsJsonArray("skipped").get(0).getAsJsonObject().get("reason").getAsString().contains("no frame"));
        assertEquals(2, check(out, "damage").get("checked").getAsInt());
    }

    @Test
    public void malformedRecordingsAreRejected() {
        for (String bad : new String[] {"not json", "[]", "{}", "{\"recordingVersion\": \"9.0\", \"frames\": [], \"events\": []}",
                "{\"recordingVersion\": \"1.0\", \"frames\": []}", "{\"recordingVersion\": \"1.0\", \"frames\": [{}], \"events\": []}",
                "{\"recordingVersion\": \"1.0\", \"frames\": [], \"events\": [{\"tick\": 1.5, \"type\": \"x\"}]}"}) {
            try {
                Validator.validate(bad, 0.5, 2);
                fail("accepted: " + bad);
            } catch (InvalidInputException expected) {
                assertNotNull(expected.code);
            }
        }
    }

    /** The shape the CrystalAnalysis mod writes: fills only, opponent without inventory or effects, extra event flag. */
    @Test
    public void framesShapedLikeTheRecorderOutputAreAccepted() throws Exception {
        String me = "{\"id\": \"Me\", \"pos\": [0.5, 65.0, 0.5], \"health\": 20.0, \"absorption\": 0.0,"
                + " \"armor\": {\"points\": 20, \"toughness\": 12.0, \"protection\": 12, \"blastProtection\": 4, \"featherFalling\": 4},"
                + " \"totemEquipped\": true, \"effects\": {\"resistance\": 0},"
                + " \"inventory\": {\"crystals\": 64, \"anchors\": 8, \"glowstone\": 8, \"pearls\": 16, \"totems\": 3, \"gapples\": 8, \"obsidian\": 64},"
                + " \"meleeDamage\": 8.0}";
        String foe = "{\"id\": \"Foe\", \"pos\": [3.5, 65.0, 0.5], \"health\": %s, \"absorption\": 0.0,"
                + " \"armor\": {\"points\": 20, \"toughness\": 12.0, \"protection\": 12, \"blastProtection\": 4, \"featherFalling\": 4},"
                + " \"totemEquipped\": true}";
        String blocks = "\"blocks\": {\"bounds\": {\"min\": [-8, 61, -8], \"max\": [8, 71, 8]},"
                + " \"fills\": [{\"from\": [-8, 64, -8], \"to\": [8, 64, -8], \"type\": \"obsidian\"}, {\"from\": [-8, 64, 0], \"to\": [8, 64, 0], \"type\": \"obsidian\"},"
                + " {\"from\": [-8, 61, -8], \"to\": [8, 61, -8], \"type\": \"unknown\"}]},";
        String rec = "{\"recordingVersion\": \"1.0\", \"minecraftVersion\": \"26.1.2\", \"frames\": ["
                + "{\"tick\": 7, \"dimension\": \"overworld\", \"players\": [" + me + ", " + String.format(foe, "20.0") + "], " + blocks + " \"crystals\": [[2, 65, 0]]},"
                + "{\"tick\": 8, \"dimension\": \"overworld\", \"players\": [" + me + ", " + String.format(foe, "9.5") + "], \"crystals\": []}],"
                + " \"events\": [{\"tick\": 8, \"actor\": \"Me\", \"type\": \"attack_crystal\", \"pos\": [2, 65, 0], \"inferred\": true}]}";
        JsonObject out = Validator.validate(rec, 0.5, 2);
        assertEquals(out.toString(), 0, out.get("skippedCount").getAsInt());
        assertEquals(2, check(out, "damage").get("checked").getAsInt());
    }
}
