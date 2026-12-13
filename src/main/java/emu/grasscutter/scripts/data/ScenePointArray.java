package emu.grasscutter.scripts.data;

import emu.grasscutter.game.world.Position;
import emu.grasscutter.net.proto.MathQuaternionOuterClass.MathQuaternion;
import emu.grasscutter.net.proto.RoutePointOuterClass;
import emu.grasscutter.utils.FileUtils;
import emu.grasscutter.utils.JsonUtils;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import lombok.*;

/**
 * The per-scene point array tables that {@code ScriptLib.SetPlatformPointArray} indexes into.
 *
 * <p>They ship as {@code Scripts/Scene/{id}/scene{id}_point_array.json}, one array per entry, and
 * were never read: platform routes created from them advertised no points at all, so the client had
 * nothing to move along and rotating-cube puzzles (which rotate purely through point arrays) sent a
 * single empty notify and then sat still.
 */
@Data
public class ScenePointArray {
    private static final Map<Integer, Map<Integer, ScenePointArray>> sceneCache =
            new ConcurrentHashMap<>();

    private int pointArrayId;
    private List<Point> platformPointList;

    @Data
    public static class Point {
        /** How a point's rotation is handed to the client; the {@code turn_mode} probes switch it. */
        public enum RotationMode {
            /** The authored encoding: an axis plus an angular speed in degrees per second. */
            AXIS_SPEED,
            /** The absolute Euler the platform should face once it has arrived. */
            TARGET_ROTATION,
            /** The Euler the platform should turn through, starting from where it stands. */
            ROTATION_DELTA,
            /** The authored axis and speed in the other speed field, for clients that read it. */
            ROTATION_SPEED
        }

        private int pointId;
        private Position position;
        private Position rotation;
        private float velocity;
        private float time;
        private boolean isReachEvent;
        private Position rotAxis;
        private float rotSpeed;
        private float arriveRange;

        /**
         * Rotation is authored as an axis plus an angular speed, which the proto carries as xyz+w.
         *
         * <p>{@code positionOverride} replaces the authored position. Rotating-cube puzzles need it:
         * the rotation arrays are shared between sites and carry the absolute coordinates of the
         * site they were authored at, so replaying a point verbatim teleports the cube there.
         */
        public RoutePointOuterClass.RoutePoint.Builder toProto(Position positionOverride) {
            return this.toProto(positionOverride, null, RotationMode.AXIS_SPEED);
        }

        /**
         * Builds the point with the requested rotation encoding.
         *
         * <p>The rotation fields share one {@code oneof}, so only one of them is ever set. {@code
         * targetRotation} is the orientation the platform ends up facing; {@link
         * RotationMode#TARGET_ROTATION} is what the Watatsumi cubes need, because the client here
         * ignores the authored axis speed while a target pose is always applied on arrival.
         */
        public RoutePointOuterClass.RoutePoint.Builder toProto(
                Position positionOverride, Position targetRotation, RotationMode mode) {
            val builder = RoutePointOuterClass.RoutePoint.newBuilder();
            val position = positionOverride != null ? positionOverride : this.position;
            if (position != null) {
                builder.setPosition(position.toProto());
            }
            switch (mode) {
                case TARGET_ROTATION -> {
                    if (targetRotation != null) {
                        builder.setRotation(targetRotation.toProto());
                    }
                }
                case ROTATION_DELTA ->
                        builder.setRotation(
                                rotateEuler(null, this.rotAxis, this.getRotationDegrees())
                                        .toProto());
                case ROTATION_SPEED -> {
                    if (this.rotSpeed != 0f && this.rotAxis != null) {
                        builder.setRotationSpeed(this.axisSpeed());
                    }
                }
                default -> {
                    if (this.rotSpeed != 0f && this.rotAxis != null) {
                        builder.setAxisSpeed(this.axisSpeed());
                    } else if (this.rotation != null
                            && (this.rotation.getX() != 0f
                                    || this.rotation.getY() != 0f
                                    || this.rotation.getZ() != 0f)) {
                        builder.setRotation(this.rotation.toProto());
                    }
                }
            }
            if (this.time > 0f) {
                builder.setTime(this.time);
            } else if (this.velocity != 0f) {
                builder.setVelocity(this.velocity);
            }
            builder.setHasReachEvent(this.isReachEvent);
            if (this.arriveRange > 0f) {
                builder.setArriveRange(this.arriveRange);
            }
            return builder;
        }

        /** Seconds this point takes, used to schedule the authored reach event. */
        public double getDuration() {
            if (this.time > 0f) return this.time;
            // Velocity-only points need the distance to the previous point, which the caller does
            // not have here; the game's own default step is a second.
            return 1d;
        }

        /** The authored rotation as a quaternion: the axis in xyz, degrees per second in w. */
        private MathQuaternion axisSpeed() {
            return MathQuaternion.newBuilder()
                    .setX(this.rotAxis.getX())
                    .setY(this.rotAxis.getY())
                    .setZ(this.rotAxis.getZ())
                    .setW(this.rotSpeed)
                    .build();
        }

        /** Degrees this point turns the platform through over {@link #getDuration()}. */
        public double getRotationDegrees() {
            return this.rotSpeed * this.getDuration();
        }

        /**
         * The orientation this point leaves the platform in, given the one it starts from.
         *
         * <p>Turn-mode selections replay one point per hit, so the caller keeps the result and feeds
         * it back in for the next turn; that is how a cube accumulates 90 degree steps while every
         * selection stays a single point.
         */
        public Position advanceRotation(Position from) {
            if (this.rotAxis == null || this.rotSpeed == 0f) {
                return from != null ? new Position(from) : new Position();
            }
            return rotateEuler(from, this.rotAxis, this.getRotationDegrees());
        }

        /**
         * Turns {@code euler} through {@code degrees} around {@code axis}, both in world space.
         *
         * <p>The quaternion layout matches the one {@code BaseRoute} writes into the platform start
         * rotation, so the orientation fed back into the route is exactly what the client reads.
         */
        private static Position rotateEuler(Position euler, Position axis, double degrees) {
            double ax = axis.getX();
            double ay = axis.getY();
            double az = axis.getZ();
            double length = Math.sqrt(ax * ax + ay * ay + az * az);
            if (length <= 0d) return euler != null ? new Position(euler) : new Position();

            double qx = Math.toRadians(euler == null ? 0d : euler.getX()) * 0.5d;
            double qy = Math.toRadians(euler == null ? 0d : euler.getY()) * 0.5d;
            double qz = Math.toRadians(euler == null ? 0d : euler.getZ()) * 0.5d;
            double cx = Math.cos(qx);
            double sx = Math.sin(qx);
            double cy = Math.cos(qy);
            double sy = Math.sin(qy);
            double cz = Math.cos(qz);
            double sz = Math.sin(qz);

            double bw = cy * cx * cz + sy * sx * sz;
            double bx = cz * cy * sx + cx * sy * sz;
            double by = cz * cx * sy - cy * sx * sz;
            double bz = cy * cx * sz - cz * sy * sx;

            double half = Math.toRadians(degrees) * 0.5d;
            double s = Math.sin(half) / length;
            double dw = Math.cos(half);
            double dx = ax * s;
            double dy = ay * s;
            double dz = az * s;

            double w = dw * bw - dx * bx - dy * by - dz * bz;
            double x = dw * bx + dx * bw + dy * bz - dz * by;
            double y = dw * by - dx * bz + dy * bw + dz * bx;
            double z = dw * bz + dx * by - dy * bx + dz * bw;

            double pitch = Math.asin(Math.max(-1d, Math.min(1d, 2d * (w * x - y * z))));
            double yaw = Math.atan2(2d * (x * z + w * y), 1d - 2d * (x * x + y * y));
            double roll = Math.atan2(2d * (x * y + w * z), 1d - 2d * (x * x + z * z));
            return new Position(
                    (float) Math.toDegrees(pitch),
                    (float) Math.toDegrees(yaw),
                    (float) Math.toDegrees(roll));
        }
    }

    public Optional<Point> getPoint(int pointId) {
        if (this.platformPointList == null) return Optional.empty();
        return this.platformPointList.stream().filter(p -> p.getPointId() == pointId).findFirst();
    }

    /**
     * Builds the route points the client needs for the requested point ids.
     *
     * <p>{@code var3} is the list of points to play, in order: the rotating cubes pass {@code {1}}
     * for "turn another 90 degrees" and the authored 180/270 starts pass {@code {2}}/{@code {3}},
     * and each of those points carries its own rotation speed (90/180/270 degrees per second for one
     * second). Treating the ids as cumulative would make every cube overshoot.
     *
     * <p>{@code positionOverride} replaces each point's authored position; see {@link
     * Point#toProto(Position)}.
     */
    public List<RoutePointOuterClass.RoutePoint> toProtoPoints(
            int[] pointIds, Position positionOverride) {
        return this.toProtoPoints(
                pointIds, positionOverride, null, Point.RotationMode.AXIS_SPEED);
    }

    /**
     * Builds the requested points with an explicit rotation encoding.
     *
     * <p>{@code rotationBase} is the orientation the platform is facing when the selection starts.
     * When it is given, every point is turned from it by its own axis and speed and the base is
     * advanced point by point, so {@link Point.RotationMode#TARGET_ROTATION} selections chain
     * instead of all facing the same way. The advanced orientation is written back into {@code
     * rotationBase}, which the route keeps so the next selection carries on from there.
     */
    public List<RoutePointOuterClass.RoutePoint> toProtoPoints(
            int[] pointIds,
            Position positionOverride,
            Position rotationBase,
            Point.RotationMode mode) {
        val result = new ArrayList<RoutePointOuterClass.RoutePoint>();
        for (val point : this.select(pointIds)) {
            val target = rotationBase != null ? point.advanceRotation(rotationBase) : null;
            result.add(point.toProto(positionOverride, target, mode).build());
            if (target != null) rotationBase.set(target);
        }
        return result;
    }

    /** The points a selection plays, in order; an empty selection plays the whole array. */
    private List<Point> select(int[] pointIds) {
        if (this.platformPointList == null || this.platformPointList.isEmpty()) return List.of();
        if (pointIds == null || pointIds.length == 0) return this.platformPointList;

        val result = new ArrayList<Point>();
        for (int pointId : pointIds) {
            this.getPoint(pointId).ifPresent(result::add);
        }
        return result;
    }

    /** Plays the requested points exactly as authored, at their authored coordinates. */
    public List<RoutePointOuterClass.RoutePoint> toProtoPoints(int[] pointIds) {
        return this.toProtoPoints(pointIds, null);
    }

    public static ScenePointArray get(int sceneId, int pointArrayId) {
        return loadScene(sceneId).get(pointArrayId);
    }

    public static Map<Integer, ScenePointArray> loadScene(int sceneId) {
        return sceneCache.computeIfAbsent(sceneId, ScenePointArray::readScene);
    }

    private static Map<Integer, ScenePointArray> readScene(int sceneId) {
        val result = new HashMap<Integer, ScenePointArray>();
        val path = FileUtils.getScriptPath(String.format("Scene/%d/scene%d_point_array.json", sceneId, sceneId));
        try {
            val arrays = JsonUtils.loadToListLenient(path, ScenePointArray.class);
            for (val array : arrays) {
                if (array.getPointArrayId() != 0) result.put(array.getPointArrayId(), array);
            }
        } catch (Exception ignored) {
            // Scenes without an authored point array simply have no arrays to resolve.
        }
        return result;
    }

    /** Drops the cache; only tests need this. */
    public static void clearCache() {
        sceneCache.clear();
    }
}
