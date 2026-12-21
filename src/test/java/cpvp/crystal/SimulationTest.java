package cpvp.crystal;

import static cpvp.Fixtures.*;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import cpvp.action.Actions.*;
import cpvp.crystal.Combat.Kind;
import cpvp.pattern.GameEvent;
import cpvp.state.BlockPos;
import cpvp.state.GameState;
import cpvp.state.PlayerState;
import cpvp.state.World;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class SimulationTest {
    private static final double EPS = 1e-9;
    private final CrystalMode mode = new CrystalMode();

    private static boolean has(List<GameEvent> events, String type, String actor) {
        return events.stream().anyMatch(e -> e.type().equals(type) && actor.equals(e.actor()));
    }

    @Test
    public void armorFormulaMatchesHandCalculation() {
        PlayerState p = new PlayerState();
        p.armor = 20; p.toughness = 12; p.protection = 16;
        // armor: 20 - 10/(2+12/4) = 18 -> x(1-18/25) = 2.8 ; protection EPF 16 -> x(1-16/25) = 1.008
        assertEquals(1.008, Combat.reduce(p, 10, Kind.EXPLOSION), 1e-9);
        // fall damage skips armor; feather falling counts triple, EPF capped at 20
        p.featherFalling = 4;
        assertEquals(5 * 0.2, Combat.reduce(p, 5, Kind.FALL), 1e-9);
        p.resistance = 1;
        assertEquals(1.008 * 0.8, Combat.reduce(p, 10, Kind.MELEE), 1e-9);
    }

    @Test
    public void explosionFormulaMatchesHandCalculationInTheOpen() {
        GameState s = state(request());
        // p1 at (3.5,1,0.5); blast at (2.5,1,0.5) power 6: distance 1, full exposure
        double impact = 1 - 1.0 / 12;
        double expected = (impact * impact + impact) / 2 * 7 * 12 + 1;
        assertEquals(1.0, Combat.exposure(s.world, s.players[1], 2.5, 1, 0.5), EPS);
        assertEquals(expected, Combat.rawExplosion(s.world, s.players[1], 2.5, 1, 0.5, 6, mode.rules), EPS);
        assertEquals(0, Combat.rawExplosion(s.world, s.players[1], 3.5, 1, 13.0, 6, mode.rules), EPS);
    }

    @Test
    public void wallsAndHolesReduceExplosionDamage() {
        JsonObject r = request();
        double open = Combat.estimate(state(r).world, state(r).players[1], 1.5, 1, 0.5, 6, mode.rules);
        block(r, 2, 1, 0, "obsidian");
        block(r, 2, 2, 0, "obsidian");
        GameState walled = state(r);
        assertEquals(0, Combat.exposure(walled.world, walled.players[1], 1.5, 1, 0.5), EPS);
        double behindWall = Combat.estimate(walled.world, walled.players[1], 1.5, 1, 0.5, 6, mode.rules);
        assertTrue(behindWall < open / 10);

        JsonObject h = request();
        hole(h, 3, 1, 0); // p1 now stands in a hole; a crystal on the rim sits at y=2
        GameState holed = state(h);
        double exposure = Combat.exposure(holed.world, holed.players[1], 2.5, 2, 0.5);
        assertTrue("partly covered: " + exposure, exposure > 0 && exposure < 1);
    }

    @Test
    public void placingThenHittingACrystalDamagesBothByDistance() {
        GameState s0 = state(request());
        GameState s = act(mode, s0, 0, new PlaceCrystal(new BlockPos(2, 1, 0)), null);
        assertEquals(63, s.players[0].crystals);
        assertEquals(List.of(new BlockPos(2, 1, 0)), s.crystals);
        s = act(mode, s, 0, new AttackCrystal(new BlockPos(2, 1, 0)), null);
        assertTrue(s.crystals.isEmpty());
        double lost0 = 20 - s.players[0].health, lost1 = 20 - s.players[1].health;
        assertTrue("both hurt", lost0 > 0 && lost1 > 0);
        assertTrue("the closer player takes more", lost1 > lost0);
        // the input state is untouched
        assertEquals(64, s0.players[0].crystals);
        assertEquals(20, s0.players[1].health, EPS);
        assertTrue(s0.crystals.isEmpty());
    }

    @Test
    public void totemPopsOnLethalDamageAndDeathWithoutOne() {
        JsonObject r = request();
        crystal(r, 2, 1, 0);
        player(r, 1).addProperty("health", 3);
        inventory(r, 1).addProperty("totems", 1);
        List<GameEvent> events = new ArrayList<>();
        GameState s = mode.apply(state(r), new AttackCrystal(new BlockPos(2, 1, 0)), events);
        PlayerState p1 = s.players[1];
        assertTrue(p1.alive);
        assertEquals(1, p1.health, EPS);
        assertEquals(mode.rules.totemAbsorption, p1.absorption, EPS);
        assertEquals(0, p1.totems);
        assertFalse(p1.totemEquipped);
        assertTrue(has(events, "totem_pop", "p1"));
        assertFalse(s.isOver());

        player(r, 1).addProperty("totemEquipped", false);
        events.clear();
        s = mode.apply(state(r), new AttackCrystal(new BlockPos(2, 1, 0)), events);
        assertFalse(s.players[1].alive);
        assertTrue(s.isOver());
        assertTrue(has(events, "death", "p1"));
        assertEquals("a spare totem that is not in hand does not save you", 1, s.players[1].totems);
    }

    @Test
    public void chainedCrystalsExplodeTogetherAndInvulnerabilityAbsorbsTheEqualSecondHit() {
        JsonObject one = request();
        crystal(one, 2, 1, 0);
        JsonObject two = request();
        crystal(two, 2, 1, 0);
        crystal(two, 4, 1, 0); // mirror image around p1: same raw damage
        List<GameEvent> events = new ArrayList<>();
        GameState a = mode.apply(state(one), new AttackCrystal(new BlockPos(2, 1, 0)), null);
        GameState b = mode.apply(state(two), new AttackCrystal(new BlockPos(2, 1, 0)), events);
        assertTrue(b.crystals.isEmpty());
        assertTrue(events.stream().anyMatch(e -> e.type().equals("crystal_chain")));
        assertEquals(a.players[1].health, b.players[1].health, EPS);

        Rules noFrames = new Rules();
        noFrames.invulnerabilityTicks = 0;
        GameState c = new CrystalMode(noFrames, new Weights()).apply(state(two), new AttackCrystal(new BlockPos(2, 1, 0)), null);
        assertTrue(c.players[1].health < b.players[1].health);
    }

    @Test
    public void anchorSequencePlacesChargesAndExplodes() {
        GameState s = state(request());
        BlockPos at = new BlockPos(2, 1, 0);
        s = act(mode, s, 0, new PlaceAnchor(at), null);
        assertEquals(World.ANCHOR, s.world.get(2, 1, 0));
        assertEquals(7, s.players[0].anchors);
        s = act(mode, s, 0, new ChargeAnchor(at), null);
        assertEquals(World.ANCHOR_CHARGED, s.world.get(2, 1, 0));
        assertEquals(7, s.players[0].glowstone);
        List<GameEvent> events = new ArrayList<>();
        s = act(mode, s, 0, new DetonateAnchor(at), events);
        assertEquals(World.AIR, s.world.get(2, 1, 0));
        assertTrue(s.players[1].health < 20);
        assertTrue(has(events, "detonate_anchor", "p0"));
    }

    @Test
    public void pearlLandsLaterWithFallDamageAndCooldown() {
        GameState s = state(request());
        List<GameEvent> events = new ArrayList<>();
        s = mode.apply(s, new ThrowPearl(new BlockPos(-6, 1, 0)), events);
        assertEquals(15, s.players[0].pearls);
        assertEquals(1, s.pending.size());
        assertEquals("still in flight", 0.5, s.players[0].x, EPS);
        int landTick = s.pending.get(0).tick();
        assertEquals((int) Math.ceil(6.0 / mode.rules.pearlBlocksPerTick), landTick);

        s = waitUntil(mode, s, landTick - 1, events);
        assertEquals(0.5, s.players[0].x, EPS);
        assertFalse("pearl on cooldown / in flight", mode.generate(act(mode, s, 1, new Wait(), null)).stream().anyMatch(a -> a instanceof ThrowPearl));
        s = waitUntil(mode, s, landTick + 2, events);
        assertEquals(-5.5, s.players[0].x, EPS);
        assertEquals(1, s.players[0].y, EPS);
        assertTrue(s.pending.isEmpty());
        assertEquals(20 - Combat.reduce(s.players[0], mode.rules.pearlDamage, Kind.FALL), s.players[0].health, EPS);
        assertEquals(mode.rules.pearlCooldownTicks, s.players[0].pearlReadyTick);
        GameEvent land = events.stream().filter(e -> e.type().equals("pearl_land")).findFirst().orElseThrow();
        assertEquals(landTick, land.tick());
        assertEquals(new BlockPos(-6, 1, 0), land.pos());
    }

    @Test
    public void slowActionsLetTheOpponentActSeveralTimes() {
        GameState s = mode.apply(state(request()), new Melee(), null); // p0 busy for meleeTicks
        assertTrue(s.players[1].health < 20);
        int opponentTurns = 0;
        while (s.actor() == 1) { s = mode.apply(s, new Wait(), null); opponentTurns++; }
        assertEquals(mode.rules.meleeTicks, s.time());
        assertTrue(opponentTurns >= mode.rules.meleeTicks / mode.rules.waitTicks);
    }

    @Test
    public void gappleTakesEffectOnlyWhenFinished() {
        GameState s = mode.apply(state(request()), new EatGapple(), null);
        assertEquals(0, s.players[0].absorption, EPS);
        assertEquals(7, s.players[0].gapples);
        s = waitUntil(mode, s, mode.rules.eatGappleTicks, null);
        assertEquals(mode.rules.gappleAbsorption, s.players[0].absorption, EPS);
        assertEquals(mode.rules.gappleResistance, s.players[0].resistance);
    }

    @Test
    public void blastsBreakWeakBlocksButNotObsidian() {
        JsonObject r = request();
        crystal(r, 2, 1, 0);
        block(r, 2, 1, 2, "solid");
        GameState s = mode.apply(state(r), new AttackCrystal(new BlockPos(2, 1, 0)), null);
        assertEquals(World.AIR, s.world.get(2, 1, 2));
        assertEquals(World.OBSIDIAN, s.world.get(2, 0, 0));
    }

    @Test
    public void equipTotemBlockAndMoveUpdateState() {
        JsonObject r = request();
        player(r, 0).addProperty("totemEquipped", false);
        GameState s = mode.apply(state(r), new EquipTotem(), null);
        assertTrue(s.players[0].totemEquipped);
        s = act(mode, s, 0, new PlaceBlock(new BlockPos(1, 1, 0)), null);
        assertEquals(World.OBSIDIAN, s.world.get(1, 1, 0));
        assertEquals(63, s.players[0].obsidian);
        s = act(mode, s, 0, new Move(new BlockPos(0, 1, 1)), null);
        assertEquals(1.5, s.players[0].z, EPS);
    }

    @Test(expected = IllegalStateException.class)
    public void noActionsAfterTheGameIsOver() {
        GameState s = state(request());
        s.players[1].alive = false;
        mode.apply(s, new Wait(), null);
    }
}
