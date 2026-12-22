package cpvp;

import static cpvp.Fixtures.*;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import cpvp.action.Action;
import cpvp.action.Actions.*;
import cpvp.crystal.CrystalMode;
import cpvp.crystal.Rules;
import cpvp.crystal.Weights;
import cpvp.pattern.AirAnchorPlace;
import cpvp.pattern.DTap;
import cpvp.pattern.FlowerAnchor;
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

    @Test
    public void aPopFromTheirOwnAnchorIsAHitTheyLandedThemselves() {
        // From the newest recording: p0's crystal at 844 did not touch p1, p1's own anchor blown at 852 popped them at 853,
        // and p0's crystal at 860 hit them before they re-totemed. Had it killed them, two different players landed the hits.
        DTap d = new DTap();
        BlockPos c = new BlockPos(2, 1, 0), a = new BlockPos(0, 1, 0);
        GameEvent harmless = new GameEvent(844, "p0", "attack_crystal", c), ownAnchor = new GameEvent(852, "p1", "detonate_anchor", a);
        List<GameEvent> popAndKill = List.of(new GameEvent(853, "p1", "totem_pop", null), new GameEvent(860, "p0", "attack_crystal", c),
                new GameEvent(860, "p1", "death", null));
        List<GameEvent> ownPop = new ArrayList<>(List.of(harmless, ownAnchor));
        ownPop.addAll(popAndKill);
        PatternMatch m = d.detect(ownPop, null).get(0);
        assertEquals(0.5, m.confidence(), EPS);
        assertTrue(m.notes().contains("different_attackers"));
        assertEquals(ownAnchor, m.sequence().get(0));
        // another player's attack in the same tick as their own blast is the hit, and their own melee cannot hit them
        List<GameEvent> sameTick = new ArrayList<>(List.of(harmless, new GameEvent(852, "p0", "attack_crystal", c), ownAnchor));
        sameTick.addAll(popAndKill);
        assertEquals(1.0, d.detect(sameTick, null).get(0).confidence(), EPS);
        List<GameEvent> ownMelee = new ArrayList<>(List.of(harmless, new GameEvent(852, "p1", "melee", c)));
        ownMelee.addAll(popAndKill);
        assertEquals(1.0, d.detect(ownMelee, null).get(0).confidence(), EPS);
        // both hits their own: the rule names no case for that, so p0's latest attacks count as before (none after the pop)
        List<GameEvent> bothOwn = List.of(harmless, ownAnchor, new GameEvent(853, "p1", "totem_pop", null),
                new GameEvent(858, "p1", "detonate_anchor", a), new GameEvent(860, "p1", "death", null));
        assertEquals(0.7, d.detect(bothOwn, null).get(0).confidence(), EPS);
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
        assertEquals(List.of("melee", "place_crystal", "attack_crystal"), types(m));
        assertEquals("the melee event records the victim's cell", new BlockPos(3, 1, 0), m.sequence().get(0).pos());
        assertEquals("simulated events do not say whether the victim is in the air", 0.5, m.confidence(), EPS);
        assertTrue(m.notes().contains("airborne_unknown"));
    }

    /** Feet {@code height} above the floor of cell p, in the middle of it. */
    private static Vec3 up(BlockPos p, double height) {
        return new Vec3(p.x() + 0.5, p.y() + height, p.z() + 0.5);
    }

    /** The obsidian under crystal c going down at tick t, as a replay reports it: it does not know who placed it. */
    private static GameEvent obsidian(int t, BlockPos c) {
        return new GameEvent(t, null, "place_block", new BlockPos(c.x(), c.y() - 1, c.z()));
    }

    @Test
    public void aHitCrystalIsAHitThenACrystalWhileTheyAreStillInTheAir() {
        // Ticks from the recorded rep: hit at 24, obsidian beside their feet at 25, crystal placed at 27 and blown up at 28
        // with them 0.33 up in the air.
        HitCrystal d = new HitCrystal();
        BlockPos victim = new BlockPos(3, 1, 0), c = new BlockPos(4, 2, 1);
        GameEvent hit = new GameEvent(24, "p0", "melee", victim), place = new GameEvent(27, "p0", "place_crystal", c);
        Vec3 inAir = up(victim, 0.33);
        PatternMatch m = d.detect(List.of(hit, obsidian(25, c), place, new GameEvent(28, "p0", "attack_crystal", c, inAir)), null).get(0);
        assertEquals(1.0, m.confidence(), EPS);
        assertEquals(List.of("melee", "place_block", "place_crystal", "attack_crystal"), types(m));
        // obsidian that was already down, or the other player's, still makes a hit-crystal; it is just not one of its steps
        for (GameEvent old : List.of(obsidian(20, c), new GameEvent(25, "p1", "place_block", new BlockPos(4, 1, 1)))) {
            List<GameEvent> events = new ArrayList<>(List.of(hit, place, new GameEvent(28, "p0", "attack_crystal", c, inAir)));
            events.add(old.tick() < hit.tick() ? 0 : 1, old);
            PatternMatch onOld = d.detect(events, null).get(0);
            assertEquals(1.0, onOld.confidence(), EPS);
            assertEquals(List.of("melee", "place_crystal", "attack_crystal"), types(onOld));
        }
        assertEquals(1, d.detect(List.of(hit, place, new GameEvent(28, "p0", "attack_crystal", c, inAir)), null).size());
        assertTrue("standing again when it went off", d.detect(List.of(hit, obsidian(25, c), place,
                new GameEvent(28, "p0", "attack_crystal", c, up(victim, 0))), null).isEmpty());
        PatternMatch unknown = d.detect(List.of(hit, obsidian(25, c), place, new GameEvent(28, "p0", "attack_crystal", c)), null).get(0);
        assertEquals("not knowing whether they were in the air", 0.5, unknown.confidence(), EPS);
        assertTrue(unknown.notes().contains("airborne_unknown"));
    }

    /** p0 hits victim at 0, obsidian goes under c at 1, then p0 places the crystal and blows it up with the victim 0.5 up. */
    private static List<GameEvent> hitCrystal(String hitter, BlockPos victim, BlockPos c, int place, int boom) {
        return List.of(new GameEvent(0, hitter, "melee", victim), obsidian(1, c), new GameEvent(place, "p0", "place_crystal", c),
                new GameEvent(boom, "p0", "attack_crystal", c, up(victim, 0.5)));
    }

    @Test
    public void hitCrystalConfidenceDependsOnTimingDistanceAndOrder() {
        HitCrystal d = new HitCrystal();
        BlockPos victim = new BlockPos(3, 1, 0), near = new BlockPos(2, 1, 0), mid = new BlockPos(0, 1, 0), farAway = new BlockPos(-2, 1, 0);
        assertEquals(0.5, d.detect(hitCrystal("p0", victim, mid, 1, 2), null).get(0).confidence(), EPS);
        assertTrue(d.detect(hitCrystal("p0", victim, farAway, 1, 2), null).isEmpty());
        assertEquals(0.5, d.detect(hitCrystal("p0", victim, near, 13, 15), null).get(0).confidence(), EPS);
        assertTrue(d.detect(hitCrystal("p0", victim, near, 30, 31), null).isEmpty());
        assertTrue("crystal was already there before the hit", d.detect(List.of(obsidian(0, near), new GameEvent(0, "p0", "place_crystal", near),
                new GameEvent(1, "p0", "melee", victim), new GameEvent(2, "p0", "attack_crystal", near, up(victim, 0.5))), null).isEmpty());
        assertTrue("someone else's hit", d.detect(hitCrystal("p1", victim, near, 1, 2), null).isEmpty());
        PatternMatch unknown = d.detect(List.of(new GameEvent(0, "p0", "melee", null), obsidian(1, near), new GameEvent(1, "p0", "place_crystal", near),
                new GameEvent(2, "p0", "attack_crystal", near)), null).get(0);
        assertEquals(0.25, unknown.confidence(), EPS);
        assertTrue(unknown.notes().containsAll(List.of("victim_position_unknown", "airborne_unknown")));
    }

    @Test
    public void crystalSpamAfterOneHitIsOneHitCrystal() {
        // Ticks from a recorded hit-crystal: hit at 24, obsidian at 25, crystal at 27, blown up at 28, then spammed on the same spot.
        BlockPos victim = new BlockPos(-7227, 63, 6487), c = new BlockPos(-7226, 64, 6488), c2 = new BlockPos(-7222, 64, 6484);
        List<GameEvent> events = new ArrayList<>(List.of(new GameEvent(24, "p0", "melee", victim), obsidian(25, c), new GameEvent(27, "p0", "place_crystal", c)));
        for (int t : new int[] {28, 30, 31, 33, 34}) {
            events.add(new GameEvent(t, "p0", "place_crystal", c));
            events.add(new GameEvent(t, "p0", "attack_crystal", c));
        }
        events.add(new GameEvent(35, "p0", "attack_crystal", c));
        // A second hit afterwards is a second hit-crystal.
        events.addAll(List.of(new GameEvent(40, "p0", "melee", new BlockPos(-7223, 63, 6485)), obsidian(41, c2),
                new GameEvent(42, "p0", "place_crystal", c2), new GameEvent(43, "p0", "attack_crystal", c2)));

        List<PatternMatch> ms = new HitCrystal().detect(events, null);
        assertEquals(2, ms.size());
        assertEquals(4.0, ms.get(0).components().get("gapTicks"), EPS);
        assertEquals(3.0, ms.get(1).components().get("gapTicks"), EPS);
    }

    @Test
    public void hitCrystalDistanceIsTakenWhereTheKnockbackTookThem() {
        // From a recorded hit-crystal: the crystal went 3 columns out, where the hit was knocking the victim; it went off
        // with them 2 columns away and 0.72 up.
        BlockPos hitAt = new BlockPos(-885, 62, 6969), c = new BlockPos(-882, 63, 6969);
        List<GameEvent> events = List.of(new GameEvent(30, "p0", "melee", hitAt), obsidian(32, c), new GameEvent(34, "p0", "place_crystal", c),
                new GameEvent(35, "p0", "attack_crystal", c, new Vec3(-883.76, 62.72, 6969.31)));
        assertEquals(1.0, new HitCrystal().detect(events, null).get(0).confidence(), EPS);
        // not knowing where they went, the distance from the hit counts: 3 columns
        List<GameEvent> unknown = List.of(events.get(0), events.get(1), events.get(2), new GameEvent(35, "p0", "attack_crystal", c));
        assertEquals(0.5, new HitCrystal().detect(unknown, null).get(0).components().get("geometry"), EPS);
    }

    @Test
    public void aHitInTheSameTickAsThePlacementCounts() {
        // Recordings list a tick's placements before its hits, and a replay lists the tick's new blocks first.
        HitCrystal d = new HitCrystal();
        BlockPos victim = new BlockPos(3, 1, 0), c = new BlockPos(2, 2, 0);
        Vec3 inAir = up(victim, 0.5);
        PatternMatch m = d.detect(List.of(obsidian(3, c), new GameEvent(3, "p0", "place_crystal", c), new GameEvent(3, "p0", "melee", victim),
                new GameEvent(4, "p0", "attack_crystal", c, inAir)), null).get(0);
        assertEquals(List.of("melee", "place_block", "place_crystal", "attack_crystal"), types(m));
        // a second hit-crystal that fast after a first one is a second one, also on the first one's obsidian
        assertEquals(2, d.detect(List.of(new GameEvent(0, "p0", "melee", victim), obsidian(1, c), new GameEvent(2, "p0", "place_crystal", c),
                new GameEvent(3, "p0", "attack_crystal", c, inAir), new GameEvent(12, "p0", "place_crystal", c), new GameEvent(12, "p0", "melee", victim),
                new GameEvent(13, "p0", "attack_crystal", c, inAir)), null).size());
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
        // on a flat floor, with obsidian put down beside their feet after the hit and the crystal on it blown up while they
        // are in the air, it is a hit-crystal, also with a hole in the floor nearby
        BlockPos onFloor = new BlockPos(3, 1, 0), floorCrystal = new BlockPos(4, 2, 1);
        List<GameEvent> flat = List.of(new GameEvent(24, "p0", "melee", onFloor), obsidian(25, floorCrystal),
                new GameEvent(27, "p0", "place_crystal", floorCrystal), new GameEvent(28, "p0", "attack_crystal", floorCrystal, up(onFloor, 0.33)));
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
        // From a recorded fight: hit on flat ground, obsidian put down, hit again in the air, and thrown up 0.39 above a
        // block one higher when the crystal went off beside them. Nobody stood on a ledge: it is one hit-crystal.
        JsonObject r = request();
        block(r, 4, 1, 0, "solid");
        block(r, 5, 1, 1, "obsidian");
        World w = state(r).world;
        BlockPos c = new BlockPos(5, 2, 1), victim = new BlockPos(3, 1, 0);
        List<GameEvent> events = List.of(new GameEvent(0, "p0", "melee", victim, up(victim, 0)), obsidian(3, c),
                new GameEvent(4, "p0", "melee", victim, new Vec3(3.6, 1.4, 0.5)), new GameEvent(6, "p0", "place_crystal", c),
                new GameEvent(7, "p0", "attack_crystal", c, new Vec3(4.5, 2.39, 0.5)));
        assertTrue(new LedgeCrystal().detect(events, w).isEmpty());
        List<PatternMatch> ms = new HitCrystal().detect(events, w);
        assertEquals(1, ms.size());
    }

    @Test
    public void eachHitIsOneMoveWhicheverLabelItGets() {
        BlockPos victim = new BlockPos(3, 2, 0), c = new BlockPos(4, 2, 1);
        // a hit-crystal on obsidian put down beside their feet, then the next crystal in the drop: one hit-crystal, not a
        // ledge crystal too
        BlockPos besideFeet = new BlockPos(3, 3, 1);
        List<GameEvent> first = new ArrayList<>(List.of(LEDGE_OBSIDIAN, new GameEvent(1, "p0", "melee", victim), obsidian(2, besideFeet)));
        spam(first, besideFeet, up(victim, 0.5), 4);
        spam(first, c, at(victim), 7);
        assertEquals(1, new HitCrystal().detect(first, ledge()).size());
        assertTrue(new LedgeCrystal().detect(first, ledge()).isEmpty());
        // a pause in the spam after one hit is still one move; a second hit is a second one
        List<GameEvent> pause = new ArrayList<>(List.of(LEDGE_OBSIDIAN, new GameEvent(100, "p0", "melee", victim)));
        spam(pause, c, at(victim), 103, 106, 117);
        assertEquals(1, new LedgeCrystal().detect(pause, ledge()).size());
        List<GameEvent> twoHits = new ArrayList<>(List.of(LEDGE_OBSIDIAN, new GameEvent(100, "p0", "melee", victim)));
        spam(twoHits, c, at(victim), 104, 107);
        twoHits.add(new GameEvent(112, "p0", "melee", victim));
        spam(twoHits, c, at(victim), 115, 118);
        assertEquals(2, new LedgeCrystal().detect(twoHits, ledge()).size());
        // the hit carried them 4 columns away before the crystal went off: no move at all
        List<GameEvent> away = new ArrayList<>(List.of(LEDGE_OBSIDIAN, new GameEvent(100, "p0", "melee", victim)));
        spam(away, c, at(new BlockPos(8, 1, 0)), 109);
        assertTrue(new LedgeCrystal().detect(away, ledge()).isEmpty());
        assertTrue(new HitCrystal().detect(away, ledge()).isEmpty());
    }

    private static void spam(List<GameEvent> events, BlockPos c, Vec3 victim, int... ticks) {
        for (int t : ticks) {
            events.add(new GameEvent(t - 1, "p0", "place_crystal", c));
            events.add(new GameEvent(t, "p0", "attack_crystal", c, victim));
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

    // ---------------- flower anchor ----------------

    /** An anchor on the obsidian of flowerBase("obsidian"), at the head level of p0 standing at FEET. */
    private static final BlockPos FLOWER = new BlockPos(1, 2, 0);
    private static final Vec3 FEET = new Vec3(0.5, 1, 0.5);

    /** The y=0 floor with {@code base} at (1,1,0), level with p0's feet beside it. */
    private static World flowerBase(String base) {
        JsonObject r = request();
        block(r, 1, 1, 0, base);
        return state(r).world;
    }

    /** p0 places an anchor at FLOWER standing at {@code feet}, charges it at {@code charge} (none when negative) and blows it up at {@code boom}. */
    private static List<GameEvent> flower(Vec3 feet, int place, int charge, int boom) {
        List<GameEvent> events = new ArrayList<>(List.of(new GameEvent(place, "p0", "place_anchor", FLOWER, null, feet)));
        if (charge >= 0) events.add(new GameEvent(charge, "p0", "charge_anchor", FLOWER));
        events.add(new GameEvent(boom, "p0", "detonate_anchor", FLOWER));
        return events;
    }

    @Test
    public void anAnchorOnObsidianAtHeadLevelBlownUpIsAFlowerAnchor() {
        // Ticks from the first recorded rep: placed at 58, charged at 60, blown up at 63. The obsidian was already there.
        PatternMatch m = new FlowerAnchor().detect(flower(FEET, 58, 60, 63), flowerBase("obsidian")).get(0);
        assertEquals(FlowerAnchor.ID, m.id());
        assertEquals(1.0, m.confidence(), EPS);
        assertEquals(List.of("place_anchor", "charge_anchor", "detonate_anchor"), types(m));
        assertEquals(5.0, m.components().get("gapTicks"), EPS);
        assertTrue(m.notes().isEmpty());
        // no charge seen: the blast proves the anchor was charged
        PatternMatch uncharged = new FlowerAnchor().detect(flower(FEET, 58, -1, 63), flowerBase("obsidian")).get(0);
        assertEquals(1.0, uncharged.confidence(), EPS);
        assertEquals(List.of("place_anchor", "detonate_anchor"), types(uncharged));
    }

    @Test
    public void aFlowerAnchorNeedsObsidianLevelWithTheFeetOfAStandingPlacer() {
        FlowerAnchor d = new FlowerAnchor();
        for (String base : List.of("bedrock", "solid", "air")) assertTrue(base, d.detect(flower(FEET, 0, 2, 5), flowerBase(base)).isEmpty());
        assertTrue("anchor at feet level, on the floor", d.detect(List.of(new GameEvent(0, "p0", "place_anchor", new BlockPos(1, 1, 0), null, FEET),
                new GameEvent(5, "p0", "detonate_anchor", new BlockPos(1, 1, 0))), state(request()).world).isEmpty());
        assertTrue("placed in the air", d.detect(flower(new Vec3(0.5, 1.42, 0.5), 0, 2, 5), flowerBase("obsidian")).isEmpty());
        // a smoothed position a few hundredths off the block they stand on still counts
        for (double y : new double[] {0.97, 1.03}) assertEquals(1.0, d.detect(flower(new Vec3(0.5, y, 0.5), 0, 2, 5), flowerBase("obsidian")).get(0).confidence(), EPS);
        World w = flowerBase("obsidian");
        Vec3 smoothed = new Vec3(0.5, 1.03, 0.5);
        assertTrue("nothing under them", d.detect(flower(smoothed, 0, 2, 5), w.with(0, 0, 0, World.AIR)).isEmpty());
        assertEquals("what is under them was not seen", 1.0, d.detect(flower(smoothed, 0, 2, 5), w.with(0, 0, 0, World.UNKNOWN)).get(0).confidence(), EPS);
        // feet exactly on a block stand on it, even when the blocks seen later show it gone: a blast may have broken it since
        assertEquals("floor broken after the placement", 1.0, d.detect(flower(FEET, 0, 2, 5), w.with(0, 0, 0, World.AIR)).get(0).confidence(), EPS);
        // shortcut pinned: not feet a few thousandths up, as a recorded opponent standing often reads, since a jump over air
        // passes 1.0013 above its take-off block; such a placer whose floor a later blast broke is missed (see FlowerAnchor)
        assertTrue("smoothed feet, floor broken after the placement", d.detect(flower(new Vec3(0.5, 1.0016, 0.5), 0, 2, 5), w.with(0, 0, 0, World.AIR)).isEmpty());
    }

    /** {@code hitter} hits whoever stands in {@code cell} at {@code hit}; p0 then blows up an anchor on top of a 2-high obsidian pillar at (1,1..2,0), placed at tick 2 with feet exactly 1 block above the floor beside it. */
    private static List<GameEvent> onThePillarAfterAHit(String hitter, BlockPos cell, int hit) {
        BlockPos top = new BlockPos(1, 3, 0);
        return List.of(new GameEvent(hit, hitter, "melee", cell), new GameEvent(2, "p0", "place_anchor", top, null, new Vec3(0.5, 2, 0.5)),
                new GameEvent(6, "p0", "detonate_anchor", top));
    }

    @Test
    public void aPlayerAHitHasJustLiftedIsNotStanding() {
        // the simulator lifts a hit player exactly 1 block: feet on a whole block with nothing under them
        FlowerAnchor d = new FlowerAnchor();
        World pillar = flowerBase("obsidian").with(1, 2, 0, World.OBSIDIAN);
        BlockPos below = new BlockPos(0, 1, 0);
        assertTrue("lifted by p1's hit 2 ticks before", d.detect(onThePillarAfterAHit("p1", below, 0), pillar).isEmpty());
        // otherwise the floor under exact feet may have been broken since, as above
        assertEquals("landed by then", 1.0, d.detect(onThePillarAfterAHit("p1", below, 2 - d.airborneTicks), pillar).get(0).confidence(), EPS);
        assertEquals("their own hit", 1.0, d.detect(onThePillarAfterAHit("p0", below, 0), pillar).get(0).confidence(), EPS);
        assertEquals("hit in another column", 1.0, d.detect(onThePillarAfterAHit("p1", new BlockPos(0, 1, 3), 0), pillar).get(0).confidence(), EPS);
    }

    @Test
    public void flowerAnchorConfidenceDependsOnTimingAndWhatIsKnown() {
        FlowerAnchor d = new FlowerAnchor();
        World w = flowerBase("obsidian");
        PatternMatch noPos = d.detect(flower(null, 0, 2, 5), w).get(0);
        assertEquals(0.5, noPos.confidence(), EPS);
        assertEquals(List.of("actor_pos_unknown"), noPos.notes());
        PatternMatch noWorld = d.detect(flower(FEET, 0, 2, 5), null).get(0);
        assertEquals(0.5, noWorld.confidence(), EPS);
        assertEquals(List.of("base_unknown"), noWorld.notes());
        assertEquals(0.5, d.detect(flower(FEET, 0, 2, 5), flowerBase("unknown")).get(0).confidence(), EPS);
        PatternMatch neither = d.detect(flower(null, 0, 2, 5), null).get(0);
        assertEquals(0.25, neither.confidence(), EPS);
        assertEquals(List.of("base_unknown", "actor_pos_unknown"), neither.notes());

        assertEquals(1.0, d.detect(flower(FEET, 0, 2, 10), w).get(0).components().get("timing"), EPS);
        assertEquals(0.5, d.detect(flower(FEET, 0, 2, 15), w).get(0).confidence(), EPS);
        assertTrue(d.detect(flower(FEET, 0, 2, 20), w).isEmpty());
        assertTrue("someone else's anchor", d.detect(List.of(new GameEvent(0, "p1", "place_anchor", FLOWER, null, FEET),
                new GameEvent(2, "p0", "charge_anchor", FLOWER), new GameEvent(5, "p0", "detonate_anchor", FLOWER)), w).isEmpty());
    }

    @Test
    public void eachBlastIsTheAnchorLastPlacedInThatSpot() {
        FlowerAnchor d = new FlowerAnchor();
        World w = flowerBase("obsidian");
        // blown up and placed again in the same tick, then charged and blown up again: two flower anchors
        List<GameEvent> events = new ArrayList<>(flower(FEET, 0, 2, 5));
        events.addAll(flower(FEET, 5, 7, 9));
        List<PatternMatch> ms = d.detect(events, w);
        assertEquals(2, ms.size());
        assertEquals(0, ms.get(0).sequence().get(0).tick());
        assertEquals(List.of(5, 7, 9), ms.get(1).sequence().stream().map(GameEvent::tick).toList());
        // a second blast there without a new anchor is not another one
        events = new ArrayList<>(flower(FEET, 0, 2, 5));
        events.add(new GameEvent(8, "p0", "detonate_anchor", FLOWER));
        assertEquals(1, d.detect(events, w).size());
    }

    @Test
    public void theSimulatorSaysWhereThePlacerStood() {
        for (String floor : List.of("obsidian", "solid")) {
            JsonObject r = request();
            r.getAsJsonObject("state").getAsJsonObject("blocks").getAsJsonArray("fills").get(0).getAsJsonObject().addProperty("type", floor);
            block(r, 1, 1, 0, "obsidian");
            List<GameEvent> events = new ArrayList<>();
            GameState s = mode.apply(state(r), new PlaceAnchor(FLOWER), events);
            s = act(mode, s, 0, new ChargeAnchor(FLOWER), events);
            s = act(mode, s, 0, new DetonateAnchor(FLOWER), events);
            assertEquals(FEET, events.get(0).actorPos());
            // Engine labels a searched line with the blocks at its end: by then the blast has broken a solid floor under the placer
            assertEquals(floor, floor.equals("solid") ? World.AIR : World.OBSIDIAN, s.world.get(0, 0, 0));
            List<PatternMatch> ms = new FlowerAnchor().detect(events, s.world);
            assertEquals(floor, 1, ms.size());
            assertEquals("a searched line knows where its players stand", 1.0, ms.get(0).confidence(), EPS);
            assertEquals(List.of("place_anchor", "charge_anchor", "detonate_anchor"), types(ms.get(0)));
        }
    }

    @Test
    public void aSearchedLineKnowsAPlayerAHitLiftedIsInTheAir() {
        // p1, on a 2-high block, hits p0 beside a 2-high obsidian pillar: p0 goes up exactly 1 block, level with the pillar's
        // top, puts an anchor on it at head level, charges it and blows it up, all before landing
        JsonObject r = request();
        r.getAsJsonObject("state").getAsJsonArray("players").set(1, player("p1", 2.5, 3, 0.5));
        for (int y = 1; y <= 2; y++) {
            block(r, 1, y, 0, "obsidian");
            block(r, 2, y, 0, "obsidian");
        }
        BlockPos top = new BlockPos(1, 3, 0);
        List<GameEvent> events = new ArrayList<>();
        GameState s = act(mode, state(r), 1, new Melee(), events);
        s = act(mode, s, 0, new PlaceAnchor(top), events);
        s = act(mode, s, 0, new ChargeAnchor(top), events);
        s = act(mode, s, 0, new DetonateAnchor(top), events);
        assertTrue("still in the air at the blast", s.pending.stream().anyMatch(q -> q.kind().equals(Pending.LAND) && q.owner() == 0));
        assertEquals(new Vec3(0.5, 2, 0.5), events.stream().filter(e -> e.type().equals("place_anchor")).findFirst().get().actorPos());
        assertTrue(new FlowerAnchor().detect(events, s.world).isEmpty());
        // rules that keep hit players up longer give a detector that does too
        Rules slow = new Rules();
        slow.airborneTicks = 30;
        assertTrue(new CrystalMode(slow, new Weights()).patterns().stream().anyMatch(d -> d instanceof FlowerAnchor f && f.airborneTicks == 30));
    }

    @Test
    public void eventsBuiltWithoutTheActorsPositionLeaveItUnknown() {
        assertNull(new GameEvent(0, "p0", "place_anchor", FLOWER).actorPos());
        GameEvent withOpponent = new GameEvent(0, "p0", "place_anchor", FLOWER, FEET);
        assertEquals(FEET, withOpponent.opponentPos());
        assertNull(withOpponent.actorPos());
    }
}
