package cpvp;

import static cpvp.Fixtures.*;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import cpvp.action.Action;
import cpvp.action.Actions.*;
import cpvp.crystal.CrystalMode;
import cpvp.pattern.AirAnchorPlace;
import cpvp.pattern.DTap;
import cpvp.pattern.GameEvent;
import cpvp.pattern.HitCrystal;
import cpvp.pattern.LedgeCrystal;
import cpvp.pattern.MultiAnchor;
import cpvp.pattern.PatternMatch;
import cpvp.state.BlockPos;
import cpvp.state.GameState;
import cpvp.state.Pending;
import cpvp.state.Vec3;
import cpvp.state.World;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/** D-tap, air anchor, hit-crystal and ledge crystal: the simulator can produce the first three and the detectors grade what they see. */
public class TechniqueTest {
    private static final double EPS = 1e-9;
    private final CrystalMode mode = new CrystalMode();

    private static List<String> types(PatternMatch m) {
        return m.sequence().stream().map(GameEvent::type).toList();
    }

    /** Standing in the middle of cell p. */
    private static Vec3 at(BlockPos p) {
        return new Vec3(p.x() + 0.5, p.y(), p.z() + 0.5);
    }

    // ---------------- air anchor ----------------

    @Test
    public void airAnchorIsOfferedOnlyWithASpareAnchor() {
        JsonObject r = request();
        block(r, 2, 2, 0, "respawn_anchor_charged");
        BlockPos at = new BlockPos(2, 2, 0);
        List<Action> actions = mode.generate(state(r));
        assertTrue(actions.contains(new AirAnchor(at)));
        assertTrue(actions.contains(new DetonateAnchor(at)));
        inventory(r, 0).addProperty("anchors", 0);
        assertFalse(mode.generate(state(r)).contains(new AirAnchor(at)));
    }

    @Test
    public void airAnchorExplodesAndLeavesANewAnchorInTheSameSpot() {
        JsonObject r = request();
        block(r, 2, 2, 0, "respawn_anchor_charged"); // floating: nothing next to it
        BlockPos at = new BlockPos(2, 2, 0);
        List<GameEvent> events = new ArrayList<>();
        GameState s = mode.apply(state(r), new AirAnchor(at), events);
        assertEquals(World.ANCHOR, s.world.get(2, 2, 0));
        assertEquals(7, s.players[0].anchors);
        assertTrue(s.players[1].health < 20);

        PatternMatch m = new AirAnchorPlace().detect(events, s.world).get(0);
        assertEquals(AirAnchorPlace.ID, m.id());
        assertEquals(1.0, m.confidence(), EPS);
        assertEquals(List.of("detonate_anchor", "place_anchor"), types(m));
        assertEquals(at, m.sequence().get(1).pos());

        // the new anchor can be charged and blown again without any block to place against
        s = act(mode, s, 0, new ChargeAnchor(at), null);
        assertTrue(mode.generate(waitUntil(mode, s, s.players[0].readyTick, null)).contains(new DetonateAnchor(at)));
    }

    @Test
    public void airAnchorConfidenceDependsOnSupportTimingAndPlayer() {
        JsonObject r = request();
        block(r, 2, 1, 0, "respawn_anchor_charged"); // on the floor: an ordinary placement would also work
        List<GameEvent> events = new ArrayList<>();
        GameState s = mode.apply(state(r), new AirAnchor(new BlockPos(2, 1, 0)), events);
        PatternMatch onFloor = new AirAnchorPlace().detect(events, s.world).get(0);
        assertEquals(0.5, onFloor.confidence(), EPS);
        assertTrue(onFloor.notes().contains("placement_had_support"));
        assertEquals(0.5, new AirAnchorPlace().detect(events, null).get(0).confidence(), EPS);

        BlockPos p = new BlockPos(2, 2, 0);
        World open = state(request()).world;
        AirAnchorPlace d = new AirAnchorPlace();
        assertEquals(1.0, d.detect(List.of(new GameEvent(10, "p0", "detonate_anchor", p), new GameEvent(11, "p0", "place_anchor", p)), open).get(0).confidence(), EPS);
        double slower = d.detect(List.of(new GameEvent(10, "p0", "detonate_anchor", p), new GameEvent(12, "p0", "place_anchor", p)), open).get(0).confidence();
        assertTrue(slower > 0 && slower < 1);
        assertTrue(d.detect(List.of(new GameEvent(10, "p0", "detonate_anchor", p), new GameEvent(20, "p0", "place_anchor", p)), open).isEmpty());
        assertTrue(d.detect(List.of(new GameEvent(10, "p1", "detonate_anchor", p), new GameEvent(10, "p0", "place_anchor", p)), open).isEmpty());
        assertTrue("different block", d.detect(List.of(new GameEvent(10, "p0", "detonate_anchor", p),
                new GameEvent(10, "p0", "place_anchor", new BlockPos(3, 2, 0))), open).isEmpty());
    }

    // ---------------- d-tap ----------------

    private JsonObject lowWithTotem() {
        JsonObject r = request();
        player(r, 1).addProperty("health", 3);
        inventory(r, 1).addProperty("totems", 2);
        crystal(r, 2, 1, 0);
        return r;
    }

    @Test
    public void popThenKillWithoutReTotemIsADTap() {
        BlockPos c = new BlockPos(2, 1, 0);
        List<GameEvent> events = new ArrayList<>();
        GameState s = mode.apply(state(lowWithTotem()), new AttackCrystal(c), events);
        assertTrue("popped, not dead", s.players[1].alive && !s.players[1].totemEquipped);
        s = waitUntil(mode, s, mode.rules.invulnerabilityTicks, events); // the victim never re-equips
        s = act(mode, s, 0, new PlaceCrystal(c), events);
        s = act(mode, s, 0, new AttackCrystal(c), events);
        assertFalse(s.players[1].alive);
        assertEquals("the spare totem was never used", 1, s.players[1].totems);

        List<PatternMatch> found = new DTap().detect(events, s.world);
        assertEquals(1, found.size());
        PatternMatch m = found.get(0);
        assertEquals(1.0, m.confidence(), EPS);
        assertEquals(List.of("attack_crystal", "totem_pop", "attack_crystal", "death"), types(m));
        assertEquals("p0", m.sequence().get(0).actor());
        assertEquals("p1", m.sequence().get(3).actor());
    }

    @Test
    public void reEquippingInTimePreventsTheDTap() {
        BlockPos c = new BlockPos(2, 1, 0);
        List<GameEvent> events = new ArrayList<>();
        GameState s = mode.apply(state(lowWithTotem()), new AttackCrystal(c), events);
        s = act(mode, s, 1, new EquipTotem(), events);
        s = waitUntil(mode, s, mode.rules.invulnerabilityTicks, events);
        s = act(mode, s, 0, new PlaceCrystal(c), events);
        s = act(mode, s, 0, new AttackCrystal(c), events);
        assertTrue("second totem popped instead", s.players[1].alive);
        assertTrue(new DTap().detect(events, s.world).isEmpty());
        // a hit inside the invulnerability window that is no bigger than the first does nothing at all
        GameState early = mode.apply(state(lowWithTotem()), new AttackCrystal(c), null);
        early = act(mode, early, 0, new PlaceCrystal(c), null);
        early = act(mode, early, 0, new AttackCrystal(c), null);
        assertTrue(early.players[1].alive);
        assertEquals(mode.rules.totemAbsorption, early.players[1].absorption, EPS);
    }

    @Test
    public void dTapConfidenceReflectsTimingAndWhoAttacked() {
        DTap d = new DTap();
        BlockPos c = new BlockPos(2, 1, 0);
        List<GameEvent> noAttacker = List.of(new GameEvent(100, "p1", "totem_pop", null), new GameEvent(111, "p1", "death", null));
        PatternMatch m = d.detect(noAttacker, null).get(0);
        assertEquals(0.7, m.confidence(), EPS);
        assertTrue(m.notes().contains("attacker_unknown"));

        List<GameEvent> twoAttackers = List.of(new GameEvent(100, "p0", "attack_crystal", c), new GameEvent(100, "p1", "totem_pop", null),
                new GameEvent(111, "p2", "detonate_anchor", c), new GameEvent(111, "p1", "death", null));
        assertEquals(0.5, d.detect(twoAttackers, null).get(0).confidence(), EPS);

        List<GameEvent> slow = List.of(new GameEvent(100, "p0", "attack_crystal", c), new GameEvent(100, "p1", "totem_pop", null),
                new GameEvent(130, "p0", "attack_crystal", c), new GameEvent(130, "p1", "death", null));
        double conf = d.detect(slow, null).get(0).confidence();
        assertEquals(1 - (30 - d.fullConfidenceTicks) / (double) (d.maxGapTicks - d.fullConfidenceTicks), conf, EPS);

        List<GameEvent> tooSlow = List.of(new GameEvent(100, "p1", "totem_pop", null), new GameEvent(160, "p1", "death", null));
        assertTrue(d.detect(tooSlow, null).isEmpty());
        List<GameEvent> reEquipped = List.of(new GameEvent(100, "p1", "totem_pop", null), new GameEvent(104, "p1", "equip_totem", null),
                new GameEvent(111, "p1", "death", null));
        assertTrue(d.detect(reEquipped, null).isEmpty());
        assertTrue("death with no pop", d.detect(List.of(new GameEvent(111, "p1", "death", null)), null).isEmpty());
    }

    // ---------------- hit-crystal ----------------

    @Test
    public void meleeKnocksTheVictimUpAndTheyLandLater() {
        GameState s0 = state(request());
        GameState s = mode.apply(s0, new Melee(), null);
        assertEquals(1 + mode.rules.knockbackLift, s.players[1].y, EPS);
        assertTrue(s.pending.stream().anyMatch(q -> q.kind().equals(Pending.LAND) && q.owner() == 1));
        assertFalse("no walking while airborne", mode.generate(s).stream().anyMatch(a -> a instanceof Move));
        assertEquals("placing crystals is not delayed by the attack cooldown", mode.rules.meleeTicks, s.players[0].readyTick);
        assertFalse("attack is on cooldown", generateFor(s, 0).stream().anyMatch(a -> a instanceof Melee));
        s = waitUntil(mode, s, mode.rules.airborneTicks + 2, null);
        assertEquals(1.0, s.players[1].y, EPS);
        assertTrue(s.pending.isEmpty());
        assertEquals(1.0, s0.players[1].y, EPS);
    }

    private List<Action> generateFor(GameState s, int player) {
        while (s.actor() != player) s = mode.apply(s, new Wait(), null);
        return mode.generate(s);
    }

    @Test
    public void knockbackLiftsAVictimOutOfHoleCoverSoTheCrystalHitsHarder() {
        JsonObject r = request();
        hole(r, 3, 1, 0); // p1 stands in a hole; crystal goes on the rim block at (2,1,0) -> cell (2,2,0)
        BlockPos c = new BlockPos(2, 2, 0);
        GameState plain = act(mode, state(r), 0, new PlaceCrystal(c), null);
        plain = act(mode, plain, 0, new AttackCrystal(c), null);

        List<GameEvent> events = new ArrayList<>();
        GameState hit = mode.apply(state(r), new Melee(), events);
        double afterMelee = hit.players[1].health;
        hit = act(mode, hit, 0, new PlaceCrystal(c), events);
        hit = act(mode, hit, 0, new AttackCrystal(c), events);
        assertTrue("still airborne when the crystal goes off", events.get(events.size() - 1).tick() < mode.rules.airborneTicks);
        double crystalDamagePlain = 20 - plain.players[1].health, crystalDamageHit = afterMelee - hit.players[1].health;
        assertTrue(crystalDamageHit + " should exceed " + crystalDamagePlain, crystalDamageHit > crystalDamagePlain);

        PatternMatch m = new HitCrystal().detect(events, hit.world).get(0);
        assertEquals(1.0, m.confidence(), EPS);
        assertEquals(List.of("melee", "place_crystal", "attack_crystal"), types(m));
        assertEquals("the melee event records the victim's cell", new BlockPos(3, 1, 0), m.sequence().get(0).pos());
    }

    @Test
    public void hitCrystalConfidenceDependsOnTimingDistanceAndOrder() {
        HitCrystal d = new HitCrystal();
        BlockPos victim = new BlockPos(3, 1, 0), near = new BlockPos(2, 1, 0), mid = new BlockPos(0, 1, 0), farAway = new BlockPos(-2, 1, 0);
        assertEquals(0.5, d.detect(List.of(new GameEvent(0, "p0", "melee", victim), new GameEvent(1, "p0", "place_crystal", mid),
                new GameEvent(2, "p0", "attack_crystal", mid)), null).get(0).confidence(), EPS);
        assertTrue(d.detect(List.of(new GameEvent(0, "p0", "melee", victim), new GameEvent(1, "p0", "place_crystal", farAway),
                new GameEvent(2, "p0", "attack_crystal", farAway)), null).isEmpty());
        double late = d.detect(List.of(new GameEvent(0, "p0", "melee", victim), new GameEvent(13, "p0", "place_crystal", near),
                new GameEvent(15, "p0", "attack_crystal", near)), null).get(0).confidence();
        assertEquals(0.5, late, EPS);
        assertTrue(d.detect(List.of(new GameEvent(0, "p0", "melee", victim), new GameEvent(30, "p0", "place_crystal", near),
                new GameEvent(31, "p0", "attack_crystal", near)), null).isEmpty());
        assertTrue("crystal was already there before the hit", d.detect(List.of(new GameEvent(0, "p0", "place_crystal", near),
                new GameEvent(1, "p0", "melee", victim), new GameEvent(2, "p0", "attack_crystal", near)), null).isEmpty());
        assertTrue("someone else's hit", d.detect(List.of(new GameEvent(0, "p1", "melee", victim), new GameEvent(1, "p0", "place_crystal", near),
                new GameEvent(2, "p0", "attack_crystal", near)), null).isEmpty());
        PatternMatch unknown = d.detect(List.of(new GameEvent(0, "p0", "melee", null), new GameEvent(1, "p0", "place_crystal", near),
                new GameEvent(2, "p0", "attack_crystal", near)), null).get(0);
        assertEquals(0.5, unknown.confidence(), EPS);
        assertTrue(unknown.notes().contains("victim_position_unknown"));
    }

    @Test
    public void crystalSpamAfterOneHitIsOneHitCrystal() {
        // Ticks from a recorded hit-crystal: hit at 24, crystal at 27, blown up at 28, then spammed on the same spot.
        BlockPos victim = new BlockPos(-7227, 63, 6487), c = new BlockPos(-7226, 64, 6488), c2 = new BlockPos(-7222, 64, 6484);
        List<GameEvent> events = new ArrayList<>(List.of(new GameEvent(24, "p0", "melee", victim), new GameEvent(27, "p0", "place_crystal", c)));
        for (int t : new int[] {28, 30, 31, 33, 34}) {
            events.add(new GameEvent(t, "p0", "place_crystal", c));
            events.add(new GameEvent(t, "p0", "attack_crystal", c));
        }
        events.add(new GameEvent(35, "p0", "attack_crystal", c));
        // A second hit afterwards is a second hit-crystal.
        events.addAll(List.of(new GameEvent(40, "p0", "melee", new BlockPos(-7223, 63, 6485)), new GameEvent(42, "p0", "place_crystal", c2),
                new GameEvent(43, "p0", "attack_crystal", c2)));

        List<PatternMatch> ms = new HitCrystal().detect(events, null);
        assertEquals(2, ms.size());
        assertEquals(4.0, ms.get(0).components().get("gapTicks"), EPS);
        assertEquals(3.0, ms.get(1).components().get("gapTicks"), EPS);
    }

    @Test
    public void hitCrystalDistanceIsTakenWhereTheKnockbackTookThem() {
        // From a recorded hit-crystal: the crystal went 3 columns out, where the hit was knocking the victim; it went off 2 away.
        BlockPos hitAt = new BlockPos(-885, 62, 6969), c = new BlockPos(-882, 63, 6969), whenItWentOff = new BlockPos(-884, 62, 6969);
        List<GameEvent> events = List.of(new GameEvent(30, "p0", "melee", hitAt), new GameEvent(34, "p0", "place_crystal", c),
                new GameEvent(35, "p0", "attack_crystal", c, at(whenItWentOff)));
        assertEquals(1.0, new HitCrystal().detect(events, null).get(0).confidence(), EPS);
        // not knowing where they went, the distance from the hit counts: 3 columns
        List<GameEvent> unknown = List.of(events.get(0), events.get(1), new GameEvent(35, "p0", "attack_crystal", c));
        assertEquals(0.5, new HitCrystal().detect(unknown, null).get(0).confidence(), EPS);
    }

    @Test
    public void aHitInTheSameTickAsThePlacementCounts() {
        // Recordings list a tick's placements before its hits.
        HitCrystal d = new HitCrystal();
        BlockPos victim = new BlockPos(3, 1, 0), c = new BlockPos(2, 1, 0);
        assertEquals(1, d.detect(List.of(new GameEvent(3, "p0", "place_crystal", c), new GameEvent(3, "p0", "melee", victim),
                new GameEvent(4, "p0", "attack_crystal", c)), null).size());
        // a second hit-crystal that fast after a first one is a second one
        assertEquals(2, d.detect(List.of(new GameEvent(0, "p0", "melee", victim), new GameEvent(2, "p0", "place_crystal", c),
                new GameEvent(3, "p0", "attack_crystal", c), new GameEvent(12, "p0", "place_crystal", c), new GameEvent(12, "p0", "melee", victim),
                new GameEvent(13, "p0", "attack_crystal", c)), null).size());
    }

    // ---------------- ledge crystal ----------------

    /** p1's feet in (3,2,0) on a one-block ledge at (3,1,0) above the y=0 floor; obsidian in the drop at (4,1,1). */
    private static World ledge() {
        JsonObject r = request();
        block(r, 3, 1, 0, "solid");
        block(r, 4, 1, 1, "obsidian");
        return state(r).world;
    }

    /** The obsidian of ledge() going down during the fight, as a replay reports it. */
    private static final GameEvent LEDGE_OBSIDIAN = new GameEvent(0, "p0", "place_block", new BlockPos(4, 1, 1));

    @Test
    public void crystalAtFeetHeightBesideALedgeIsALedgeCrystalHoweverLongTheSpam() {
        // Ticks from a recorded ledge crystal: no hit, crystal blown up at 27, then spammed on the same spot.
        BlockPos victim = new BlockPos(3, 2, 0), c = new BlockPos(4, 2, 1);
        List<GameEvent> events = new ArrayList<>(List.of(LEDGE_OBSIDIAN, new GameEvent(26, "p0", "place_crystal", c)));
        for (int t : new int[] {27, 31, 32, 37, 38, 42, 43, 45}) events.add(new GameEvent(t, "p0", "attack_crystal", c, at(victim)));
        events.add(new GameEvent(60, "p0", "attack_crystal", c, at(victim))); // after a pause: a second ledge crystal

        List<PatternMatch> ms = new LedgeCrystal().detect(events, ledge());
        assertEquals(2, ms.size());
        assertEquals(1.0, ms.get(0).confidence(), EPS);
        assertEquals(27, ms.get(0).sequence().get(0).tick());
        assertEquals(60, ms.get(1).sequence().get(0).tick());
    }

    @Test
    public void ledgeCrystalNeedsTheLedge() {
        LedgeCrystal d = new LedgeCrystal();
        BlockPos victim = new BlockPos(3, 2, 0), c = new BlockPos(4, 2, 1);
        assertEquals(1, d.detect(List.of(LEDGE_OBSIDIAN, new GameEvent(1, "p0", "attack_crystal", c, at(victim))), ledge()).size());
        assertTrue("obsidian that was there all along", d.detect(List.of(new GameEvent(1, "p0", "attack_crystal", c, at(victim))), ledge()).isEmpty());
        assertTrue("obsidian filled into a flat floor", d.detect(List.of(new GameEvent(0, "p0", "place_block", new BlockPos(4, 0, 1)),
                new GameEvent(1, "p0", "attack_crystal", new BlockPos(4, 1, 1), at(new BlockPos(3, 1, 0)))), state(request()).world).isEmpty());
        assertTrue("a block above their feet", d.detect(List.of(new GameEvent(0, "p0", "place_block", new BlockPos(4, 2, 1)),
                new GameEvent(1, "p0", "attack_crystal", new BlockPos(4, 3, 1), at(victim))), ledge()).isEmpty());
        assertTrue("two columns away", d.detect(List.of(new GameEvent(0, "p0", "place_block", new BlockPos(5, 1, 1)),
                new GameEvent(1, "p0", "attack_crystal", new BlockPos(5, 2, 1), at(victim))), ledge()).isEmpty());
        assertTrue("where they stood is unknown", d.detect(List.of(LEDGE_OBSIDIAN, new GameEvent(1, "p0", "attack_crystal", c)), ledge()).isEmpty());
        PatternMatch noBlocks = d.detect(List.of(LEDGE_OBSIDIAN, new GameEvent(1, "p0", "attack_crystal", c, at(victim))), null).get(0);
        assertEquals(0.5, noBlocks.confidence(), EPS);
        assertTrue(noBlocks.notes().contains("geometry_unknown"));
    }

    @Test
    public void standingOnTheEdgeOfTheLedgeCounts() {
        // Middle of the body already over the drop, feet still on the ledge block (3,1,0): a player is 0.6 wide.
        List<GameEvent> events = List.of(LEDGE_OBSIDIAN, new GameEvent(1, "p0", "attack_crystal", new BlockPos(4, 2, 1), new Vec3(4.2, 2, 0.5)));
        assertEquals(1, new LedgeCrystal().detect(events, ledge()).size());
        assertTrue("over the drop with nothing under them", new LedgeCrystal().detect(List.of(LEDGE_OBSIDIAN,
                new GameEvent(1, "p0", "attack_crystal", new BlockPos(4, 2, 1), new Vec3(4.31, 2, 0.5))), ledge()).isEmpty());
    }

    @Test
    public void aHitCrystalOnALedgeIsALedgeCrystal() {
        BlockPos victim = new BlockPos(3, 2, 0), c = new BlockPos(4, 2, 1);
        List<GameEvent> events = List.of(LEDGE_OBSIDIAN, new GameEvent(24, "p0", "melee", victim), new GameEvent(27, "p0", "place_crystal", c),
                new GameEvent(28, "p0", "attack_crystal", c, at(victim)));
        assertTrue(new HitCrystal().detect(events, ledge()).isEmpty());
        assertEquals(1, new LedgeCrystal().detect(events, ledge()).size());
        // the same on a flat floor stays a hit-crystal, also with a hole in the floor beside the crystal's block
        BlockPos onFloor = new BlockPos(3, 1, 0), floorCrystal = new BlockPos(4, 1, 1);
        List<GameEvent> flat = List.of(new GameEvent(24, "p0", "melee", onFloor), new GameEvent(27, "p0", "place_crystal", floorCrystal),
                new GameEvent(28, "p0", "attack_crystal", floorCrystal, at(onFloor)));
        JsonObject holed = request();
        block(holed, 5, 0, 1, "air");
        for (World w : List.of(state(request()).world, state(holed).world)) {
            assertEquals(1, new HitCrystal().detect(flat, w).size());
            assertTrue(new LedgeCrystal().detect(flat, w).isEmpty());
        }
    }

    @Test
    public void aHitThatKnocksThemOffTheLedgeIsStillALedgeCrystal() {
        // From a recorded test: hit on the ledge, crystal at their feet height, and by the time it went off the hit had
        // carried them a block further, away from the crystal. Where they stood when hit decides.
        BlockPos onLedge = new BlockPos(3, 2, 0), knockedTo = new BlockPos(2, 2, 0), c = new BlockPos(4, 2, 1);
        List<GameEvent> events = List.of(LEDGE_OBSIDIAN, new GameEvent(140, "p0", "melee", onLedge), new GameEvent(144, "p0", "place_crystal", c),
                new GameEvent(145, "p0", "attack_crystal", c, at(knockedTo)));
        List<PatternMatch> ms = new LedgeCrystal().detect(events, ledge());
        assertEquals(1, ms.size());
        assertEquals(List.of("melee", "attack_crystal"), types(ms.get(0)));
        assertTrue(new HitCrystal().detect(events, ledge()).isEmpty());
    }

    @Test
    public void aLedgeCrystalUsesUpItsHit() {
        // The blast throws the victim into the drop and the next crystal goes on the low floor beside them: still one move.
        BlockPos victim = new BlockPos(3, 2, 0), c = new BlockPos(4, 2, 1), low = new BlockPos(6, 1, 0);
        List<GameEvent> events = List.of(LEDGE_OBSIDIAN, new GameEvent(1, "p0", "melee", victim), new GameEvent(3, "p0", "place_crystal", c),
                new GameEvent(4, "p0", "attack_crystal", c, at(victim)), new GameEvent(6, "p0", "place_crystal", low),
                new GameEvent(7, "p0", "attack_crystal", low, new Vec3(5.5, 1, 0.5)));
        assertEquals(1, new LedgeCrystal().detect(events, ledge()).size());
        assertTrue(new HitCrystal().detect(events, ledge()).isEmpty());
    }

    @Test
    public void aVictimKnockedIntoTheAirIsNotOnALedge() {
        // From a recorded fight: hit on flat ground, thrown up 0.39 above a block one higher when the crystal went off,
        // beside obsidian placed during the fight. Nobody stood on a ledge: it is a hit-crystal.
        JsonObject r = request();
        block(r, 4, 1, 0, "solid");
        block(r, 5, 1, 1, "obsidian");
        World w = state(r).world;
        BlockPos c = new BlockPos(5, 2, 1);
        List<GameEvent> events = List.of(new GameEvent(0, "p0", "place_block", new BlockPos(5, 1, 1)),
                new GameEvent(1, "p0", "melee", new BlockPos(3, 1, 0), new Vec3(3.5, 1, 0.5)), new GameEvent(4, "p0", "place_crystal", c),
                new GameEvent(5, "p0", "attack_crystal", c, new Vec3(4.5, 2.39, 0.5)));
        assertTrue(new LedgeCrystal().detect(events, w).isEmpty());
        assertEquals(1, new HitCrystal().detect(events, w).size());
    }

    @Test
    public void eachHitIsOneMoveWhicheverLabelItGets() {
        BlockPos victim = new BlockPos(3, 2, 0), c = new BlockPos(4, 2, 1);
        // a hit-crystal on the floor beside the ledge, then the next crystal in the drop: one hit-crystal, not a ledge crystal too
        List<GameEvent> first = new ArrayList<>(List.of(LEDGE_OBSIDIAN, new GameEvent(1, "p0", "melee", victim)));
        spam(first, new BlockPos(2, 1, 0), victim, 4);
        spam(first, c, victim, 7);
        assertEquals(1, new HitCrystal().detect(first, ledge()).size());
        assertTrue(new LedgeCrystal().detect(first, ledge()).isEmpty());
        // a pause in the spam after one hit is still one move; a second hit is a second one
        List<GameEvent> pause = new ArrayList<>(List.of(LEDGE_OBSIDIAN, new GameEvent(100, "p0", "melee", victim)));
        spam(pause, c, victim, 103, 106, 117);
        assertEquals(1, new LedgeCrystal().detect(pause, ledge()).size());
        List<GameEvent> twoHits = new ArrayList<>(List.of(LEDGE_OBSIDIAN, new GameEvent(100, "p0", "melee", victim)));
        spam(twoHits, c, victim, 104, 107);
        twoHits.add(new GameEvent(112, "p0", "melee", victim));
        spam(twoHits, c, victim, 115, 118);
        assertEquals(2, new LedgeCrystal().detect(twoHits, ledge()).size());
        // the hit carried them 4 columns away before the crystal went off: no move at all
        List<GameEvent> away = new ArrayList<>(List.of(LEDGE_OBSIDIAN, new GameEvent(100, "p0", "melee", victim)));
        spam(away, c, new BlockPos(8, 1, 0), 109);
        assertTrue(new LedgeCrystal().detect(away, ledge()).isEmpty());
        assertTrue(new HitCrystal().detect(away, ledge()).isEmpty());
    }

    private static void spam(List<GameEvent> events, BlockPos c, BlockPos victim, int... ticks) {
        for (int t : ticks) {
            events.add(new GameEvent(t - 1, "p0", "place_crystal", c));
            events.add(new GameEvent(t, "p0", "attack_crystal", c, at(victim)));
        }
    }

    // ---------------- double / triple anchor ----------------

    @Test
    public void anchorsBlownUpCloseTogetherAreADoubleOrTripleAnchor() {
        // Ticks from a recorded double anchor: blown up at 47 and 56.
        BlockPos a = new BlockPos(-1678, 42, 4006), b = new BlockPos(-1677, 41, 4006);
        List<PatternMatch> two = new MultiAnchor().detect(List.of(new GameEvent(47, "p0", "detonate_anchor", a),
                new GameEvent(56, "p0", "detonate_anchor", b)), null);
        assertEquals(1, two.size());
        assertEquals(MultiAnchor.DOUBLE, two.get(0).id());
        assertEquals(1.0, two.get(0).confidence(), EPS);
        List<PatternMatch> three = new MultiAnchor().detect(List.of(new GameEvent(47, "p0", "detonate_anchor", a),
                new GameEvent(56, "p0", "detonate_anchor", b), new GameEvent(65, "p0", "detonate_anchor", a)), null);
        assertEquals(1, three.size());
        assertEquals(MultiAnchor.TRIPLE, three.get(0).id());
        assertEquals(3.0, three.get(0).components().get("anchors"), EPS);
    }

    @Test
    public void anchorsHalfASecondApartOrFromTwoPlayersAreNotOneMove() {
        MultiAnchor d = new MultiAnchor();
        BlockPos a = new BlockPos(0, 1, 0);
        assertTrue("half a second apart", d.detect(List.of(new GameEvent(0, "p0", "detonate_anchor", a), new GameEvent(10, "p0", "detonate_anchor", a)), null).isEmpty());
        assertTrue("one each", d.detect(List.of(new GameEvent(0, "p0", "detonate_anchor", a), new GameEvent(5, "p1", "detonate_anchor", a)), null).isEmpty());
        assertEquals("two double anchors, not one run of four", 2, d.detect(List.of(new GameEvent(0, "p0", "detonate_anchor", a),
                new GameEvent(9, "p0", "detonate_anchor", a), new GameEvent(200, "p0", "detonate_anchor", a), new GameEvent(209, "p0", "detonate_anchor", a)), null).size());
    }
}
