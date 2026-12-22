package cpvp.crystal;

import cpvp.action.Action;
import cpvp.action.Actions.*;
import cpvp.state.BlockPos;
import cpvp.state.GameState;
import cpvp.state.Pending;
import cpvp.state.PlayerState;
import cpvp.state.World;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Proposes plausible legal actions for the player to move. This is a heuristic candidate set, capped by
 * {@link Rules}, not an enumeration of every legal input. Order is deterministic and doubles as search move ordering.
 */
final class CrystalGenerator {
    private final Rules r;

    CrystalGenerator(Rules r) { this.r = r; }

    private record Ranked(BlockPos pos, double rank) {}
    private static final Comparator<Ranked> BEST_FIRST =
            Comparator.comparingDouble((Ranked k) -> -k.rank).thenComparing(Ranked::pos);

    List<Action> generate(GameState s) {
        List<Action> out = new ArrayList<>();
        if (s.isOver()) return out;
        int a = s.actor();
        PlayerState me = s.players[a], opp = s.players[1 - a];
        World w = s.world;
        int now = me.readyTick;
        double ex = me.x, ey = me.y + r.eyeHeight, ez = me.z;

        // One scan of the cells in reach collects everything block-targeted.
        List<Action> detonate = new ArrayList<>(), charge = new ArrayList<>();
        List<Ranked> crystalSpots = new ArrayList<>(), anchorSpots = new ArrayList<>();
        int R = (int) Math.ceil(r.placeReach);
        int bx = (int) Math.floor(ex), by = (int) Math.floor(ey), bz = (int) Math.floor(ez);
        for (int x = bx - R; x <= bx + R; x++)
            for (int y = by - R; y <= by + R; y++)
                for (int z = bz - R; z <= bz + R; z++) {
                    if (dist(ex, ey, ez, x + 0.5, y + 0.5, z + 0.5) > r.placeReach || !w.inBounds(x, y, z)) continue;
                    byte b = w.get(x, y, z);
                    BlockPos pos = new BlockPos(x, y, z);
                    if (b == World.ANCHOR_CHARGED && s.anchorsExplode) {
                        detonate.add(new DetonateAnchor(pos));
                        if (me.anchors > 0) detonate.add(new AirAnchor(pos));
                    }
                    else if (b == World.ANCHOR && s.anchorsExplode && me.glowstone > 0) charge.add(new ChargeAnchor(pos));
                    else if ((b == World.OBSIDIAN || b == World.BEDROCK) && me.crystals > 0) {
                        Ranked k = crystalSpot(s, me, opp, x, y + 1, z, ex, ey, ez);
                        if (k != null) crystalSpots.add(k);
                    } else if (b == World.AIR && s.anchorsExplode && me.anchors > 0 && me.glowstone > 0) {
                        Ranked k = anchorSpot(s, me, opp, x, y, z);
                        if (k != null) anchorSpots.add(k);
                    }
                }

        out.addAll(detonate);
        for (BlockPos c : s.crystals)
            if (dist(ex, ey, ez, c.x() + 0.5, c.y() + 1.0, c.z() + 0.5) <= r.crystalAttackReach) out.add(new AttackCrystal(c));
        crystalSpots.sort(BEST_FIRST);
        for (int i = 0; i < Math.min(r.maxCrystalPlacements, crystalSpots.size()); i++) out.add(new PlaceCrystal(crystalSpots.get(i).pos));
        out.addAll(charge);
        anchorSpots.sort(BEST_FIRST);
        for (int i = 0; i < Math.min(r.maxAnchorPlacements, anchorSpots.size()); i++) out.add(new PlaceAnchor(anchorSpots.get(i).pos));

        if (me.meleeDamage > 0 && me.meleeReadyTick <= now && dist(me.x, me.y, me.z, opp.x, opp.y, opp.z) <= r.meleeReach) out.add(new Melee());
        if (me.totems > 0 && !me.totemEquipped) out.add(new EquipTotem());
        pearls(s, a, me, opp, now, out);
        surround(s, me, opp, out);
        if (!hasPending(s, a, Pending.LAND)) moves(s, me, opp, out); // no walking while knocked into the air
        if (me.gapples > 0 && !hasPending(s, a, Pending.GAPPLE)) out.add(new EatGapple());
        out.add(new Wait());
        return out;
    }

    /** Crystal in cell (x,y,z) above an obsidian/bedrock base. Ranked by damage dealt minus half the damage taken. */
    private Ranked crystalSpot(GameState s, PlayerState me, PlayerState opp, int x, int y, int z, double ex, double ey, double ez) {
        World w = s.world;
        if (w.get(x, y, z) != World.AIR || (r.crystalNeedsTwoAir && w.get(x, y + 1, z) != World.AIR)) return null;
        // A crystal the actor could not hit afterwards is not a useful candidate.
        if (dist(ex, ey, ez, x + 0.5, y + 1.0, z + 0.5) > r.crystalAttackReach) return null;
        BlockPos cell = new BlockPos(x, y, z);
        if (s.crystals.contains(cell) || s.crystals.contains(new BlockPos(x, y - 1, z)) || s.crystals.contains(new BlockPos(x, y + 1, z))) return null;
        for (PlayerState p : s.players) if (Combat.boxOverlaps(p, x, y, z, x + 1, y + 2, z + 1)) return null;
        double toOpp = Combat.estimate(w, opp, x + 0.5, y, z + 0.5, r.crystalPower, r);
        if (toOpp <= 0) return null;
        return new Ranked(cell, toOpp - 0.5 * Combat.estimate(w, me, x + 0.5, y, z + 0.5, r.crystalPower, r));
    }

    /** Anchor in an air cell near the opponent that has a block to place against and no entity inside. */
    private Ranked anchorSpot(GameState s, PlayerState me, PlayerState opp, int x, int y, int z) {
        World w = s.world;
        if (dist(opp.x, opp.y + 0.9, opp.z, x + 0.5, y + 0.5, z + 0.5) > 3.5) return null;
        if (!hasSupport(w, x, y, z) || occupied(s, x, y, z)) return null;
        double toOpp = Combat.estimate(w, opp, x + 0.5, y + 0.5, z + 0.5, r.anchorPower, r);
        if (toOpp <= 0) return null;
        return new Ranked(new BlockPos(x, y, z), toOpp - 0.5 * Combat.estimate(w, me, x + 0.5, y + 0.5, z + 0.5, r.anchorPower, r));
    }

    private static boolean hasSupport(World w, int x, int y, int z) {
        return World.solid(w.get(x, y - 1, z)) || World.solid(w.get(x, y + 1, z)) || World.solid(w.get(x + 1, y, z))
                || World.solid(w.get(x - 1, y, z)) || World.solid(w.get(x, y, z + 1)) || World.solid(w.get(x, y, z - 1));
    }

    /** Is the cell blocked by a player or a crystal (crystals are two cells tall)? */
    private static boolean occupied(GameState s, int x, int y, int z) {
        for (PlayerState p : s.players) if (p.alive && Combat.boxOverlaps(p, x, y, z, x + 1, y + 1, z + 1)) return true;
        return s.crystals.contains(new BlockPos(x, y, z)) || s.crystals.contains(new BlockPos(x, y - 1, z));
    }

    private static boolean hasPending(GameState s, int owner, String kind) {
        for (Pending q : s.pending) if (q.owner() == owner && q.kind().equals(kind)) return true;
        return false;
    }

    /** Pearl targets: the nearest holes, plus the escape square that ends farthest from the opponent. */
    private void pearls(GameState s, int a, PlayerState me, PlayerState opp, int now, List<Action> out) {
        if (me.pearls <= 0 || me.pearlReadyTick > now || hasPending(s, a, Pending.PEARL)) return;
        World w = s.world;
        BlockPos feet = BlockPos.of(me.x, me.y, me.z);
        List<Ranked> holes = new ArrayList<>();
        for (BlockPos h : w.holes()) {
            double d = dist(me.x, me.y, me.z, h.x() + 0.5, h.y(), h.z() + 0.5);
            if (!h.equals(feet) && d <= r.pearlRange && !occupied(s, h.x(), h.y(), h.z())) holes.add(new Ranked(h, -d));
        }
        holes.sort(BEST_FIRST);
        List<BlockPos> targets = new ArrayList<>();
        for (int i = 0; i < Math.min(r.maxPearlHoles, holes.size()); i++) targets.add(holes.get(i).pos);

        List<Ranked> escapes = new ArrayList<>();
        int d = r.pearlEscapeDistance;
        if (d <= r.pearlRange)
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    int x = feet.x() + dx * d, z = feet.z() + dz * d;
                    for (int y = feet.y() + 3; y >= feet.y() - 4; y--)
                        if (w.standable(x, y, z)) {
                            BlockPos t = new BlockPos(x, y, z);
                            if (!targets.contains(t)) escapes.add(new Ranked(t, dist(opp.x, opp.y, opp.z, x + 0.5, y, z + 0.5)));
                            break;
                        }
                }
        escapes.sort(BEST_FIRST);
        for (int i = 0; i < Math.min(r.maxPearlEscapes, escapes.size()); i++) targets.add(escapes.get(i).pos);
        for (BlockPos t : targets) out.add(new ThrowPearl(t));
    }

    /** Obsidian beside the actor's own feet, opponent-facing sides first. */
    private void surround(GameState s, PlayerState me, PlayerState opp, List<Action> out) {
        if (me.obsidian <= 0) return;
        BlockPos f = BlockPos.of(me.x, me.y, me.z);
        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        List<Ranked> spots = new ArrayList<>();
        for (int[] d : sides) {
            int x = f.x() + d[0], z = f.z() + d[1];
            if (s.world.inBounds(x, f.y(), z) && s.world.get(x, f.y(), z) == World.AIR && hasSupport(s.world, x, f.y(), z) && !occupied(s, x, f.y(), z))
                spots.add(new Ranked(new BlockPos(x, f.y(), z), -dist(opp.x, opp.y, opp.z, x + 0.5, f.y(), z + 0.5)));
        }
        spots.sort(BEST_FIRST);
        for (int i = 0; i < Math.min(r.maxSurroundPlacements, spots.size()); i++) out.add(new PlaceBlock(spots.get(i).pos));
    }

    /** One-block steps in 8 directions: level, one up (jump) or up to three down. Diagonals may not cut corners. */
    private void moves(GameState s, PlayerState me, PlayerState opp, List<Action> out) {
        World w = s.world;
        BlockPos f = BlockPos.of(me.x, me.y, me.z);
        BlockPos oppFeet = BlockPos.of(opp.x, opp.y, opp.z);
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                int x = f.x() + dx, z = f.z() + dz;
                BlockPos to = null;
                if (w.standable(x, f.y() + 1, z) && World.passable(w.get(f.x(), f.y() + 2, f.z()))) {
                    to = new BlockPos(x, f.y() + 1, z);
                } else if (World.passable(w.get(x, f.y(), z)) && World.passable(w.get(x, f.y() + 1, z))) {
                    for (int y = f.y(); y >= f.y() - 3 && to == null; y--) {
                        if (!World.passable(w.get(x, y, z))) break;
                        if (w.standable(x, y, z)) to = new BlockPos(x, y, z);
                    }
                }
                if (to == null || to.equals(oppFeet)) continue;
                // crystals are solid entities, two cells tall
                if (s.crystals.contains(to) || s.crystals.contains(new BlockPos(to.x(), to.y() - 1, to.z())) || s.crystals.contains(new BlockPos(to.x(), to.y() + 1, to.z()))) continue;
                if (dx != 0 && dz != 0) { // both orthogonal neighbours must be open at body height of the higher of the two cells
                    int y = Math.max(f.y(), to.y());
                    if (!open(w, f.x() + dx, y, f.z()) || !open(w, f.x(), y, f.z() + dz)) continue;
                }
                out.add(new Move(to));
            }
    }

    private static boolean open(World w, int x, int y, int z) {
        return World.passable(w.get(x, y, z)) && World.passable(w.get(x, y + 1, z));
    }

    private static double dist(double ax, double ay, double az, double bx, double by, double bz) {
        double dx = ax - bx, dy = ay - by, dz = az - bz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
