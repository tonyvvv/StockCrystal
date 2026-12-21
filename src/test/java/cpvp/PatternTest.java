package cpvp;

import static cpvp.Fixtures.*;
import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import cpvp.action.Actions.*;
import cpvp.api.Engine;
import cpvp.crystal.CrystalMode;
import cpvp.pattern.GameEvent;
import cpvp.pattern.PatternMatch;
import cpvp.pattern.PearlToHoleAfterAnchor;
import cpvp.state.BlockPos;
import cpvp.state.GameState;
import cpvp.state.World;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/** pearl_to_hole_after_anchor: detected from simulated play and from supplied replay events, with graded confidence. */
public class PatternTest {
    private static final double EPS = 1e-9;
    private static final BlockPos ANCHOR = new BlockPos(2, 1, 0), HOLE = new BlockPos(-9, 1, 0);
    private final CrystalMode mode = new CrystalMode();
    private final PearlToHoleAfterAnchor detector = new PearlToHoleAfterAnchor();

    private static JsonObject setup() {
        JsonObject r = request();
        block(r, ANCHOR.x(), ANCHOR.y(), ANCHOR.z(), "respawn_anchor_charged");
        hole(r, HOLE.x(), HOLE.y(), HOLE.z());
        return r;
    }

    /** p0 detonates the anchor, idles for delayTicks, pearls to target; play continues until untilTick. */
    private GameState play(JsonObject r, int delayTicks, BlockPos target, int untilTick, List<GameEvent> events) {
        GameState s = mode.apply(state(r), new DetonateAnchor(ANCHOR), events);
        s = waitUntil(mode, s, delayTicks, events);
        s = act(mode, s, 0, new ThrowPearl(target), events);
        return waitUntil(mode, s, untilTick, events);
    }

    @Test
    public void promptPearlIntoAHoleIsDetectedWithFullConfidence() {
        List<GameEvent> events = new ArrayList<>();
        GameState end = play(setup(), 0, HOLE, 40, events);
        assertEquals("the player really is in the hole", -8.5, end.players[0].x, EPS);
        List<PatternMatch> found = detector.detect(events, end.world);
        assertEquals(1, found.size());
        PatternMatch m = found.get(0);
        assertEquals(PearlToHoleAfterAnchor.ID, m.id());
        assertEquals(1.0, m.confidence(), EPS);
        assertEquals(List.of("detonate_anchor", "throw_pearl", "pearl_land"), m.sequence().stream().map(GameEvent::type).toList());
        assertTrue(m.sequence().stream().allMatch(e -> "p0".equals(e.actor())));
        assertEquals(HOLE, m.sequence().get(2).pos());
        assertTrue(m.notes().isEmpty());
    }

    @Test
    public void confidenceFallsWithTheDelayAndVanishesPastTheWindow() {
        List<GameEvent> events = new ArrayList<>();
        GameState end = play(setup(), 24, HOLE, 80, events);
        PatternMatch m = detector.detect(events, end.world).get(0);
        double gap = m.components().get("gapTicks");
        assertTrue(gap >= 24 && gap <= detector.maxGapTicks);
        double expected = 1 - (gap - detector.fullConfidenceTicks) / (detector.maxGapTicks - detector.fullConfidenceTicks);
        assertEquals(expected, m.confidence(), EPS);
        assertTrue(m.confidence() > 0 && m.confidence() < 1);

        events.clear();
        end = play(setup(), 60, HOLE, 120, events);
        assertTrue(detector.detect(events, end.world).isEmpty());
    }

    @Test
    public void geometryDecidesBetweenHoleNearHoleAndOpenGround() {
        List<GameEvent> events = new ArrayList<>();
        GameState end = play(setup(), 0, new BlockPos(-6, 1, 5), 40, events); // open ground
        assertTrue(detector.detect(events, end.world).isEmpty());

        events.clear();
        end = play(setup(), 0, HOLE, 40, events);
        World oneSideOpen = end.world.with(HOLE.x() + 1, HOLE.y(), HOLE.z(), World.AIR);
        PatternMatch near = detector.detect(events, oneSideOpen).get(0);
        assertEquals(0.5, near.components().get("geometry"), EPS);
        assertEquals(0.5, near.confidence(), EPS);

        World twoSidesOpen = oneSideOpen.with(HOLE.x() - 1, HOLE.y(), HOLE.z(), World.AIR);
        assertTrue(detector.detect(events, twoSidesOpen).isEmpty());
    }

    @Test
    public void missingDataLowersConfidenceAndIsReported() {
        List<GameEvent> events = new ArrayList<>();
        GameState end = play(setup(), 0, HOLE, 40, events);

        PatternMatch noWorld = detector.detect(events, null).get(0);
        assertEquals(0.5, noWorld.confidence(), EPS);
        assertTrue(noWorld.notes().contains("geometry_unknown"));

        World unknownSide = end.world.with(HOLE.x() + 1, HOLE.y(), HOLE.z(), World.UNKNOWN);
        PatternMatch partial = detector.detect(events, unknownSide).get(0);
        assertEquals(0.5, partial.confidence(), EPS);
        assertTrue(partial.notes().contains("geometry_unknown"));

        // pearl still in the air when the record ends
        events.clear();
        end = play(setup(), 0, HOLE, 4, events);
        assertFalse(end.pending.isEmpty());
        PatternMatch flying = detector.detect(events, end.world).get(0);
        assertEquals(0.8, flying.confidence(), EPS);
        assertTrue(flying.notes().contains("landing_not_observed"));
        assertEquals(2, flying.sequence().size());
    }

    @Test
    public void someoneElsesAnchorOrNoAnchorIsNotAMatch() {
        List<GameEvent> other = List.of(
                new GameEvent(0, "p1", "detonate_anchor", ANCHOR),
                new GameEvent(2, "p0", "throw_pearl", HOLE),
                new GameEvent(9, "p0", "pearl_land", HOLE));
        World world = state(setup()).world;
        assertTrue(detector.detect(other, world).isEmpty());
        assertTrue(detector.detect(other.subList(1, 3), world).isEmpty());
        assertTrue("pearl before the anchor", detector.detect(List.of(
                new GameEvent(0, "p0", "throw_pearl", HOLE),
                new GameEvent(3, "p0", "detonate_anchor", ANCHOR),
                new GameEvent(9, "p0", "pearl_land", HOLE)), world).isEmpty());
    }

    @Test
    public void engineReportsThePatternForReplayEventsAndForSearchedLines() throws Exception {
        JsonObject r = setup();
        r.getAsJsonObject("state").addProperty("tick", 500);
        JsonArray events = new JsonArray();
        String[][] rows = {{"470", "detonate_anchor"}, {"476", "throw_pearl"}, {"484", "pearl_land"}};
        for (String[] row : rows) {
            JsonObject e = new JsonObject();
            e.addProperty("tick", Integer.parseInt(row[0]));
            e.addProperty("actor", "p0");
            e.addProperty("type", row[1]);
            if (!row[1].equals("detonate_anchor")) e.add("pos", xyz(HOLE.x(), HOLE.y(), HOLE.z()));
            events.add(e);
        }
        r.add("events", events);
        r.getAsJsonObject("limits").addProperty("maxDepth", 1);
        JsonObject out = Engine.analyze(Engine.parse(r.toString()), () -> false);

        JsonObject seen = out.getAsJsonArray("observedPatterns").get(0).getAsJsonObject();
        assertEquals(PearlToHoleAfterAnchor.ID, seen.get("id").getAsString());
        assertEquals(1.0, seen.get("confidence").getAsDouble(), EPS);
        assertEquals(470, seen.getAsJsonArray("sequence").get(0).getAsJsonObject().get("tick").getAsInt());
        assertTrue(seen.getAsJsonArray("notes").toString().contains("geometry_from_snapshot_world"));
        assertFalse("no quality labels in raw output", out.toString().toLowerCase().matches(".*(brilliant|blunder|mistake|inaccuracy).*"));
        for (var c : out.getAsJsonArray("candidates")) assertTrue(c.getAsJsonObject().has("patterns"));
    }
}
