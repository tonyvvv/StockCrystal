package cpvp.crystal;

import static cpvp.Fixtures.*;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import cpvp.action.Action;
import cpvp.action.Actions.*;
import cpvp.state.BlockPos;
import cpvp.state.GameState;
import cpvp.state.World;
import java.util.List;
import org.junit.Test;

public class ActionGenerationTest {
    private final CrystalMode mode = new CrystalMode();

    private static long count(List<Action> actions, Class<?> type) {
        return actions.stream().filter(type::isInstance).count();
    }

    @Test
    public void flatDuelOffersTheCoreActionKinds() {
        GameState s = state(request());
        List<Action> actions = mode.generate(s);
        assertEquals("all 8 steps are open on flat ground", 8, count(actions, Move.class));
        assertEquals(1, count(actions, Wait.class));
        assertEquals(1, count(actions, Melee.class));
        assertEquals(1, count(actions, EatGapple.class));
        assertEquals(0, count(actions, AttackCrystal.class));
        assertEquals(0, count(actions, EquipTotem.class));
        long crystals = count(actions, PlaceCrystal.class);
        assertTrue(crystals > 0 && crystals <= mode.rules.maxCrystalPlacements);
        long anchors = count(actions, PlaceAnchor.class);
        assertTrue(anchors > 0 && anchors <= mode.rules.maxAnchorPlacements);
        assertEquals("no holes on flat ground, so only the escape pearl", mode.rules.maxPearlEscapes, count(actions, ThrowPearl.class));
        assertTrue(count(actions, PlaceBlock.class) <= mode.rules.maxSurroundPlacements);
    }

    @Test
    public void crystalPlacementsAreLegal() {
        GameState s = state(request());
        for (Action a : mode.generate(s)) {
            if (!(a instanceof PlaceCrystal)) continue;
            BlockPos c = a.pos();
            assertEquals(World.AIR, s.world.get(c.x(), c.y(), c.z()));
            assertEquals(World.OBSIDIAN, s.world.get(c.x(), c.y() - 1, c.z()));
            for (var p : s.players) assertFalse("crystal inside a player", Combat.boxOverlaps(p, c.x(), c.y(), c.z(), c.x() + 1, c.y() + 2, c.z() + 1));
        }
    }

    @Test
    public void inventoryGatesActions() {
        JsonObject r = request();
        for (String item : List.of("crystals", "anchors", "pearls", "gapples", "obsidian")) inventory(r, 0).addProperty(item, 0);
        List<Action> actions = mode.generate(state(r));
        for (Class<?> c : List.of(PlaceCrystal.class, PlaceAnchor.class, ThrowPearl.class, EatGapple.class, PlaceBlock.class))
            assertEquals(c.getSimpleName(), 0, count(actions, c));
    }

    @Test
    public void anchorsNeedGlowstoneAndDoNotWorkInTheNether() {
        JsonObject r = request();
        inventory(r, 0).addProperty("glowstone", 0);
        assertEquals(0, count(mode.generate(state(r)), PlaceAnchor.class));

        r = request();
        block(r, 2, 1, 0, "respawn_anchor_charged");
        assertEquals(1, count(mode.generate(state(r)), DetonateAnchor.class));
        r.getAsJsonObject("state").addProperty("dimension", "nether");
        List<Action> nether = mode.generate(state(r));
        assertEquals(0, count(nether, DetonateAnchor.class) + count(nether, PlaceAnchor.class) + count(nether, ChargeAnchor.class));
    }

    @Test
    public void unchargedAnchorInReachCanBeCharged() {
        JsonObject r = request();
        block(r, 2, 1, 0, "respawn_anchor");
        List<Action> actions = mode.generate(state(r));
        assertTrue(actions.contains(new ChargeAnchor(new BlockPos(2, 1, 0))));
        assertEquals(0, count(actions, DetonateAnchor.class));
    }

    @Test
    public void existingCrystalInReachCanBeAttacked() {
        JsonObject r = request();
        crystal(r, 2, 1, 0);
        crystal(r, 10, 1, 10); // out of reach
        List<Action> actions = mode.generate(state(r));
        assertEquals(1, count(actions, AttackCrystal.class));
        assertTrue(actions.contains(new AttackCrystal(new BlockPos(2, 1, 0))));

        r = request();
        crystal(r, 1, 1, 0);
        actions = mode.generate(state(r));
        assertFalse("cannot walk into a crystal", actions.contains(new Move(new BlockPos(1, 1, 0))));
        assertEquals(7, count(actions, Move.class));
    }

    @Test
    public void pearlsTargetHolesAndRespectCooldown() {
        JsonObject r = request();
        hole(r, -6, 1, 0);
        assertTrue(mode.generate(state(r)).contains(new ThrowPearl(new BlockPos(-6, 1, 0))));
        player(r, 0).addProperty("pearlCooldownTicks", 15);
        assertEquals(0, count(mode.generate(state(r)), ThrowPearl.class));
    }

    @Test
    public void totemCanBeEquippedOnlyWhenNotHeld() {
        JsonObject r = request();
        player(r, 0).addProperty("totemEquipped", false);
        assertEquals(1, count(mode.generate(state(r)), EquipTotem.class));
        inventory(r, 0).addProperty("totems", 0);
        assertEquals(0, count(mode.generate(state(r)), EquipTotem.class));
    }

    @Test
    public void wallsBlockMovesAndMeleeNeedsRange() {
        JsonObject r = request();
        block(r, 1, 1, 0, "obsidian");
        block(r, 1, 2, 0, "obsidian");
        player(r, 1).getAsJsonArray("pos").set(0, new com.google.gson.JsonPrimitive(9.5));
        List<Action> actions = mode.generate(state(r));
        assertFalse(actions.contains(new Move(new BlockPos(1, 1, 0))));
        assertFalse("diagonals may not cut the wall corner", actions.contains(new Move(new BlockPos(1, 1, 1))));
        assertEquals(5, count(actions, Move.class));
        assertEquals(0, count(actions, Melee.class));
    }

    @Test
    public void stepsGoUpOneBlockAndDownIntoHoles() {
        JsonObject r = request();
        block(r, 1, 1, 0, "obsidian");  // one-high step east
        block(r, -1, 0, 0, "air");      // pit west ...
        List<Action> actions = mode.generate(state(r));
        assertTrue(actions.contains(new Move(new BlockPos(1, 2, 0))));
        assertFalse("the pit has no floor inside the world", actions.contains(new Move(new BlockPos(-1, 0, 0))));
    }

    @Test
    public void generationIsDeterministicAndEmptyWhenOver() {
        GameState s = state(request());
        assertEquals(mode.generate(s), mode.generate(s));
        assertEquals(mode.generate(s), mode.generate(state(request())));
        s.players[1].alive = false;
        assertTrue(mode.generate(s).isEmpty());
    }
}
