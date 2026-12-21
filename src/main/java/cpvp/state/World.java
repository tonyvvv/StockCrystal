package cpvp.state;

import java.util.ArrayList;
import java.util.List;

/**
 * Immutable dense block grid. Mutations return a new World, so states can share one safely during search.
 * Only full-cube blocks are modeled. UNKNOWN marks cells the snapshot could not observe: nobody can stand in,
 * stand on or place against them, and explosion rays pass through them (no assumed shielding).
 */
public final class World {
    public static final byte AIR = 0, OBSIDIAN = 1, BEDROCK = 2, SOLID = 3, ANCHOR = 4, ANCHOR_CHARGED = 5, UNKNOWN = 6;
    public static final String[] NAMES =
            {"air", "obsidian", "bedrock", "solid", "respawn_anchor", "respawn_anchor_charged", "unknown"};

    public final int minX, minY, minZ, sx, sy, sz;
    public final byte outside;
    private final byte[] cells;
    private List<BlockPos> holes; // lazy; safe because the grid never changes

    /** Takes ownership of {@code cells} (length sx*sy*sz, see {@link #index}). */
    public World(int minX, int minY, int minZ, int sx, int sy, int sz, byte outside, byte[] cells) {
        if (cells.length != sx * sy * sz) throw new IllegalArgumentException("cells length");
        this.minX = minX; this.minY = minY; this.minZ = minZ;
        this.sx = sx; this.sy = sy; this.sz = sz;
        this.outside = outside;
        this.cells = cells;
    }

    public static byte typeOf(String name) {
        for (byte i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return i;
        return -1;
    }

    /** Array index of a cell, or -1 when out of bounds. */
    public int index(int x, int y, int z) {
        int dx = x - minX, dy = y - minY, dz = z - minZ;
        if (dx < 0 || dy < 0 || dz < 0 || dx >= sx || dy >= sy || dz >= sz) return -1;
        return (dy * sz + dz) * sx + dx;
    }

    public boolean inBounds(int x, int y, int z) { return index(x, y, z) >= 0; }

    public byte get(int x, int y, int z) {
        int i = index(x, y, z);
        return i < 0 ? outside : cells[i];
    }

    public World with(int x, int y, int z, byte type) {
        int i = index(x, y, z);
        if (i < 0) throw new IllegalArgumentException("block change outside world bounds");
        if (cells[i] == type) return this;
        byte[] c = cells.clone();
        c[i] = type;
        return new World(minX, minY, minZ, sx, sy, sz, outside, c);
    }

    /** Removes weak SOLID blocks whose centre is within {@code radius} of the point. Crude stand-in for vanilla's random block rays. */
    public World breakWeak(double cx, double cy, double cz, double radius) {
        byte[] c = null;
        int r = (int) Math.ceil(radius);
        int bx = (int) Math.floor(cx), by = (int) Math.floor(cy), bz = (int) Math.floor(cz);
        for (int y = by - r; y <= by + r; y++)
            for (int z = bz - r; z <= bz + r; z++)
                for (int x = bx - r; x <= bx + r; x++) {
                    int i = index(x, y, z);
                    if (i < 0 || cells[i] != SOLID) continue;
                    double dx = x + 0.5 - cx, dy = y + 0.5 - cy, dz = z + 0.5 - cz;
                    if (dx * dx + dy * dy + dz * dz > radius * radius) continue;
                    if (c == null) c = cells.clone();
                    c[i] = AIR;
                }
        return c == null ? this : new World(minX, minY, minZ, sx, sy, sz, outside, c);
    }

    public static boolean passable(byte b) { return b == AIR; }
    public static boolean solid(byte b) { return b != AIR && b != UNKNOWN; }
    public static boolean blastResistant(byte b) { return b == OBSIDIAN || b == BEDROCK || b == ANCHOR || b == ANCHOR_CHARGED; }

    public boolean standable(int x, int y, int z) {
        return passable(get(x, y, z)) && passable(get(x, y + 1, z)) && solid(get(x, y - 1, z));
    }

    /** Number (0..4) of blast-resistant blocks horizontally adjacent to the cell. */
    public int holeSides(int x, int y, int z) {
        int n = 0;
        if (blastResistant(get(x + 1, y, z))) n++;
        if (blastResistant(get(x - 1, y, z))) n++;
        if (blastResistant(get(x, y, z + 1))) n++;
        if (blastResistant(get(x, y, z - 1))) n++;
        return n;
    }

    /** A "hole": standable cell with a blast-resistant floor and four blast-resistant sides at feet level. */
    public boolean isHole(int x, int y, int z) {
        return standable(x, y, z) && blastResistant(get(x, y - 1, z)) && holeSides(x, y, z) == 4;
    }

    public List<BlockPos> holes() {
        List<BlockPos> h = holes;
        if (h == null) {
            h = new ArrayList<>();
            for (int x = minX; x < minX + sx; x++)
                for (int y = minY; y < minY + sy; y++)
                    for (int z = minZ; z < minZ + sz; z++)
                        if (isHole(x, y, z)) h.add(new BlockPos(x, y, z));
            holes = h;
        }
        return h;
    }

    public int unknownCount() {
        int n = 0;
        for (byte b : cells) if (b == UNKNOWN) n++;
        return n;
    }

    /** True when no ray-blocking block lies on the segment. Voxel traversal (Amanatides-Woo). */
    public boolean rayClear(double x0, double y0, double z0, double x1, double y1, double z1) {
        // Pull the end a hair toward the start so an endpoint lying on a block face belongs to the near cell.
        x1 += (x0 - x1) * 1e-7; y1 += (y0 - y1) * 1e-7; z1 += (z0 - z1) * 1e-7;
        int x = (int) Math.floor(x0), y = (int) Math.floor(y0), z = (int) Math.floor(z0);
        int ex = (int) Math.floor(x1), ey = (int) Math.floor(y1), ez = (int) Math.floor(z1);
        double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        int stX = dx > 0 ? 1 : dx < 0 ? -1 : 0, stY = dy > 0 ? 1 : dy < 0 ? -1 : 0, stZ = dz > 0 ? 1 : dz < 0 ? -1 : 0;
        double inf = Double.POSITIVE_INFINITY;
        double tdX = stX == 0 ? inf : 1 / Math.abs(dx), tdY = stY == 0 ? inf : 1 / Math.abs(dy), tdZ = stZ == 0 ? inf : 1 / Math.abs(dz);
        double tX = stX == 0 ? inf : (stX > 0 ? x + 1 - x0 : x0 - x) * tdX;
        double tY = stY == 0 ? inf : (stY > 0 ? y + 1 - y0 : y0 - y) * tdY;
        double tZ = stZ == 0 ? inf : (stZ > 0 ? z + 1 - z0 : z0 - z) * tdZ;
        for (int i = 0; i < 512; i++) {
            byte b = get(x, y, z);
            if (b != AIR && b != UNKNOWN) return false;
            if (x == ex && y == ey && z == ez) return true;
            if (tX <= tY && tX <= tZ) { if (tX > 1) return true; x += stX; tX += tdX; }
            else if (tY <= tZ) { if (tY > 1) return true; y += stY; tY += tdY; }
            else { if (tZ > 1) return true; z += stZ; tZ += tdZ; }
        }
        return true;
    }
}
