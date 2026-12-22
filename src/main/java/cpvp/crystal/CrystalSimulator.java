package cpvp.crystal;

import cpvp.action.Action;
import cpvp.action.Actions.*;
import cpvp.crystal.Combat.Kind;
import cpvp.pattern.GameEvent;
import cpvp.state.BlockPos;
import cpvp.state.GameState;
import cpvp.state.Pending;
import cpvp.state.PlayerState;
import cpvp.state.Vec3;
import cpvp.state.World;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/** Applies one action and advances time. Expects actions produced by {@link CrystalGenerator}; it does not re-check legality. */
final class CrystalSimulator {
    private final Rules r;

    CrystalSimulator(Rules r) { this.r = r; }

    GameState apply(GameState in, Action action, List<GameEvent> ev) {
        if (in.isOver()) throw new IllegalStateException("game is over");
        GameState s = in.copy();
        int a = s.actor();
        PlayerState p = s.players[a], opp = s.players[1 - a];
        int t = p.readyTick, cost;
        BlockPos pos = action.pos();
        // Events use raw names so replay data and simulated lines look the same to pattern detectors.
        if (action instanceof AirAnchor) emit(ev, t, p, "detonate_anchor", pos);
        else emit(ev, t, p, action.type(), action instanceof Melee ? BlockPos.of(opp.x, opp.y, opp.z) : pos);

        if (action instanceof PlaceCrystal) {
            p.crystals--;
            s.crystals.add(pos);
            Collections.sort(s.crystals);
            cost = r.placeCrystalTicks;
        } else if (action instanceof AttackCrystal) {
            s.crystals.remove(pos);
            explode(s, pos.x() + 0.5, pos.y(), pos.z() + 0.5, r.crystalPower, t, ev);
            cost = r.attackCrystalTicks;
        } else if (action instanceof PlaceAnchor) {
            p.anchors--;
            s.world = s.world.with(pos.x(), pos.y(), pos.z(), World.ANCHOR);
            cost = r.placeAnchorTicks;
        } else if (action instanceof ChargeAnchor) {
            p.glowstone--;
            s.world = s.world.with(pos.x(), pos.y(), pos.z(), World.ANCHOR_CHARGED);
            cost = r.chargeAnchorTicks;
        } else if (action instanceof DetonateAnchor) {
            s.world = s.world.with(pos.x(), pos.y(), pos.z(), World.AIR); // the anchor is gone before the blast
            explode(s, pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5, r.anchorPower, t, ev);
            cost = r.detonateAnchorTicks;
        } else if (action instanceof AirAnchor) {
            s.world = s.world.with(pos.x(), pos.y(), pos.z(), World.AIR);
            explode(s, pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5, r.anchorPower, t, ev);
            p.anchors--;
            s.world = s.world.with(pos.x(), pos.y(), pos.z(), World.ANCHOR);
            emit(ev, t, p, "place_anchor", pos);
            cost = r.detonateAnchorTicks;
        } else if (action instanceof Move) {
            double dx = pos.x() + 0.5 - p.x, dz = pos.z() + 0.5 - p.z;
            cost = Math.max(1, (int) Math.ceil(Math.sqrt(dx * dx + dz * dz) / r.walkBlocksPerTick))
                    + (pos.y() != (int) Math.floor(p.y) ? r.verticalMoveExtraTicks : 0);
            p.x = pos.x() + 0.5; p.y = pos.y(); p.z = pos.z() + 0.5;
        } else if (action instanceof ThrowPearl) {
            p.pearls--;
            p.pearlReadyTick = t + r.pearlCooldownTicks;
            double dx = pos.x() + 0.5 - p.x, dy = pos.y() - p.y, dz = pos.z() + 0.5 - p.z;
            int flight = Math.max(3, (int) Math.ceil(Math.sqrt(dx * dx + dy * dy + dz * dz) / r.pearlBlocksPerTick));
            s.pending.add(new Pending(Pending.PEARL, a, pos, t + flight));
            cost = r.throwPearlTicks;
        } else if (action instanceof PlaceBlock) {
            p.obsidian--;
            s.world = s.world.with(pos.x(), pos.y(), pos.z(), World.OBSIDIAN);
            cost = r.placeBlockTicks;
        } else if (action instanceof Melee) {
            damage(s, opp, p.meleeDamage, Kind.MELEE, t, ev);
            knockUp(s, 1 - a, t);
            p.meleeReadyTick = t + r.meleeCooldownTicks;
            cost = r.meleeTicks;
        } else if (action instanceof EquipTotem) {
            p.totemEquipped = true;
            cost = r.equipTotemTicks;
        } else if (action instanceof EatGapple) {
            p.gapples--;
            s.pending.add(new Pending(Pending.GAPPLE, a, null, t + r.eatGappleTicks));
            cost = r.eatGappleTicks;
        } else if (action instanceof Wait) {
            cost = r.waitTicks;
        } else {
            throw new IllegalArgumentException("action not supported by crystal_pvp: " + action.type());
        }

        p.readyTick = t + cost;
        s.lastActor = a;
        resolvePending(s, ev);
        return s;
    }

    /** Resolves delayed effects that are due before the next action. */
    private void resolvePending(GameState s, List<GameEvent> ev) {
        while (!s.isOver()) {
            int now = s.time();
            Pending due = null;
            for (Pending q : s.pending) if (q.tick() <= now && (due == null || q.tick() < due.tick())) due = q;
            if (due == null) return;
            s.pending.remove(due);
            PlayerState p = s.players[due.owner()];
            if (due.kind().equals(Pending.PEARL)) {
                BlockPos to = due.target();
                p.x = to.x() + 0.5; p.y = to.y(); p.z = to.z() + 0.5;
                emit(ev, due.tick(), p, "pearl_land", to);
                damage(s, p, r.pearlDamage, Kind.FALL, due.tick(), ev);
            } else if (due.kind().equals(Pending.LAND)) {
                int x = (int) Math.floor(p.x), y = (int) Math.floor(p.y), z = (int) Math.floor(p.z);
                for (int i = 0; i < 8 && !s.world.standable(x, y, z); i++) y--;
                if (s.world.standable(x, y, z)) p.y = y;
            } else {
                p.absorption = Math.max(p.absorption, r.gappleAbsorption);
                p.resistance = Math.max(p.resistance, r.gappleResistance);
                emit(ev, due.tick(), p, "gapple_eaten", null);
            }
        }
    }

    /** Knockback, vertical part only: a grounded victim with headroom is lifted and lands airborneTicks later. */
    private void knockUp(GameState s, int victim, int tick) {
        PlayerState v = s.players[victim];
        if (!v.alive || r.knockbackLift <= 0) return;
        for (Pending q : s.pending) if (q.owner() == victim && q.kind().equals(Pending.LAND)) return; // already airborne
        int x = (int) Math.floor(v.x), z = (int) Math.floor(v.z);
        if (!World.passable(s.world.get(x, (int) Math.floor(v.y + r.knockbackLift + Combat.HEIGHT), z))) return;
        v.y += r.knockbackLift;
        s.pending.add(new Pending(Pending.LAND, victim, null, tick + r.airborneTicks));
    }

    /** One blast plus any crystals it sets off, all in the same tick. */
    private void explode(GameState s, double cx, double cy, double cz, double power, int tick, List<GameEvent> ev) {
        ArrayDeque<double[]> queue = new ArrayDeque<>();
        queue.add(new double[] {cx, cy, cz, power});
        while (!queue.isEmpty()) {
            double[] e = queue.poll();
            World w = s.world; // damage and chaining see the blocks as they were before this blast breaks any
            for (PlayerState p : s.players)
                if (p.alive) {
                    double raw = Combat.rawExplosion(w, p, e[0], e[1], e[2], e[3], r);
                    if (raw > 0) damage(s, p, raw, Kind.EXPLOSION, tick, ev);
                }
            for (Iterator<BlockPos> it = s.crystals.iterator(); it.hasNext(); ) {
                BlockPos c = it.next();
                double x = c.x() + 0.5, y = c.y() + 1.0, z = c.z() + 0.5; // crystal centre
                double d2 = (x - e[0]) * (x - e[0]) + (y - e[1]) * (y - e[1]) + (z - e[2]) * (z - e[2]);
                if (d2 <= 4 * e[3] * e[3] && w.rayClear(x, y, z, e[0], e[1], e[2])) {
                    it.remove();
                    emit(ev, tick, null, "crystal_chain", c);
                    queue.add(new double[] {c.x() + 0.5, c.y(), c.z() + 0.5, r.crystalPower});
                }
            }
            s.world = w.breakWeak(e[0], e[1], e[2], r.blockBreakRadius);
        }
    }

    private void damage(GameState s, PlayerState p, double raw, Kind kind, int tick, List<GameEvent> ev) {
        if (!p.alive || raw <= 0) return;
        if (tick - p.hurtTick < r.invulnerabilityTicks) { // only the excess over the window's biggest hit lands
            if (raw <= p.hurtAmount) return;
            double excess = raw - p.hurtAmount;
            p.hurtAmount = raw;
            raw = excess;
        } else {
            p.hurtTick = tick;
            p.hurtAmount = raw;
        }
        double dmg = Combat.reduce(p, raw, kind);
        double absorbed = Math.min(p.absorption, dmg);
        p.absorption -= absorbed;
        p.health -= dmg - absorbed;
        if (p.health > 0) return;
        if (p.totemEquipped && p.totems > 0) {
            p.totems--;
            p.totemEquipped = false;
            p.health = 1;
            p.absorption = r.totemAbsorption;
            emit(ev, tick, p, "totem_pop", null);
        } else {
            p.health = 0;
            p.alive = false;
            emit(ev, tick, p, "death", null);
        }
    }

    private static void emit(List<GameEvent> ev, int tick, PlayerState p, String type, BlockPos pos) {
        if (ev != null) ev.add(p == null ? new GameEvent(tick, null, type, pos) : new GameEvent(tick, p.id, type, pos, null, new Vec3(p.x, p.y, p.z)));
    }
}
