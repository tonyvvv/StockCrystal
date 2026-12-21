package cpvp.crystal;

import cpvp.state.PlayerState;
import cpvp.state.World;

/** Damage maths. Follows the structure of vanilla's explosion and armor formulas; not validated against a live game. */
final class Combat {
    private Combat() {}

    enum Kind { EXPLOSION, FALL, MELEE }

    static final double HALF_WIDTH = 0.3, HEIGHT = 1.8;

    /** Fraction of sample rays from the player's bounding box that reach the blast centre (vanilla getSeenPercent layout: 3x5x3). */
    static double exposure(World w, PlayerState p, double cx, double cy, double cz) {
        final int nxz = 3, ny = 5;
        final double stepXZ = 1 / (2 * HALF_WIDTH * 2 + 1), stepY = 1 / (HEIGHT * 2 + 1);
        final double off = (1 - Math.floor(1 / stepXZ) * stepXZ) / 2;
        int clear = 0;
        for (int i = 0; i < nxz; i++)
            for (int j = 0; j < ny; j++)
                for (int k = 0; k < nxz; k++) {
                    double px = p.x - HALF_WIDTH + i * stepXZ * 2 * HALF_WIDTH + off;
                    double py = p.y + j * stepY * HEIGHT;
                    double pz = p.z - HALF_WIDTH + k * stepXZ * 2 * HALF_WIDTH + off;
                    if (w.rayClear(px, py, pz, cx, cy, cz)) clear++;
                }
        return clear / (double) (nxz * ny * nxz);
    }

    /** Explosion damage before armor, after difficulty scaling. 0 when out of range. */
    static double rawExplosion(World w, PlayerState p, double cx, double cy, double cz, double power, Rules r) {
        double diameter = 2 * power;
        double dx = p.x - cx, dy = p.y - cy, dz = p.z - cz;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist > diameter) return 0;
        double impact = (1 - dist / diameter) * exposure(w, p, cx, cy, cz);
        double dmg = (impact * impact + impact) / 2 * 7 * diameter + 1;
        if (r.truncateExplosionDamage) dmg = Math.floor(dmg);
        if (r.difficulty.equals("easy")) dmg = Math.min(dmg / 2 + 1, dmg);
        else if (r.difficulty.equals("hard")) dmg *= 1.5;
        return dmg;
    }

    /** Armor, Resistance, then protection enchantments, in vanilla order. */
    static double reduce(PlayerState p, double dmg, Kind kind) {
        if (kind != Kind.FALL) {
            double g = Math.max(p.armor * 0.2, Math.min(20, p.armor - dmg / (2 + p.toughness / 4)));
            dmg *= 1 - Math.min(20, g) / 25;
        }
        if (p.resistance > 0) dmg *= Math.max(0, 1 - 0.2 * p.resistance);
        int epf = p.protection + (kind == Kind.EXPLOSION ? 2 * p.blastProtection : kind == Kind.FALL ? 3 * p.featherFalling : 0);
        dmg *= 1 - Math.min(20, epf) / 25.0;
        return Math.max(0, dmg);
    }

    /** Damage a blast at the point would deal to the player after reductions, ignoring invulnerability frames. */
    static double estimate(World w, PlayerState p, double cx, double cy, double cz, double power, Rules r) {
        double raw = rawExplosion(w, p, cx, cy, cz, power, r);
        return raw <= 0 ? 0 : reduce(p, raw, Kind.EXPLOSION);
    }

    /** Does the player's bounding box overlap the box [x0,x1) x [y0,y1) x [z0,z1)? */
    static boolean boxOverlaps(PlayerState p, double x0, double y0, double z0, double x1, double y1, double z1) {
        return p.x + HALF_WIDTH > x0 && p.x - HALF_WIDTH < x1 && p.y + HEIGHT > y0 && p.y < y1
                && p.z + HALF_WIDTH > z0 && p.z - HALF_WIDTH < z1;
    }
}
