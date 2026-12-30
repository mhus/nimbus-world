package de.mhus.nimbus.world.generator.modelbuilder;

import de.mhus.nimbus.generated.types.Vector3Int;

/** Exact place or direction in the world, +y is up. */
public record Vec3(double x, double y, double z) {

    public static final Vec3 UP = new Vec3(0, 1, 0);

    /**
     * Unit vector.
     *
     * @param heading   direction seen from above in radians
     * @param elevation angle above the horizon in radians
     */
    public static Vec3 direction(double heading, double elevation) {
        double level = Math.cos(elevation);
        return new Vec3(Math.cos(heading) * level, Math.sin(elevation), Math.sin(heading) * level);
    }

    public Vec3 plus(Vec3 other) {
        return new Vec3(x + other.x, y + other.y, z + other.z);
    }

    public Vec3 minus(Vec3 other) {
        return new Vec3(x - other.x, y - other.y, z - other.z);
    }

    public Vec3 times(double factor) {
        return new Vec3(x * factor, y * factor, z * factor);
    }

    public double length() {
        return Math.sqrt(x * x + y * y + z * z);
    }

    /** Up if it has no length. */
    public Vec3 normalized() {
        double length = length();
        return length == 0 ? UP : times(1 / length);
    }

    public Vec3 middle(Vec3 other) {
        return plus(other).times(0.5);
    }

    /** The block position it is in. */
    public Vector3Int toPosition() {
        return Vector3Int.builder()
                .x((int) Math.floor(x))
                .y((int) Math.floor(y))
                .z((int) Math.floor(z))
                .build();
    }

    /** Seen from the lower corner of a block position. */
    public Vec3 relativeTo(Vector3Int position) {
        return new Vec3(x - position.getX(), y - position.getY(), z - position.getZ());
    }
}
