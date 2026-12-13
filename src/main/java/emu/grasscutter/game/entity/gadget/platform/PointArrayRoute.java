package emu.grasscutter.game.entity.gadget.platform;

import emu.grasscutter.game.world.Position;
import emu.grasscutter.net.proto.*;
import emu.grasscutter.net.proto.MovingPlatformTypeOuterClass.MovingPlatformType;
import emu.grasscutter.net.proto.RouteOuterClass.Route;
import emu.grasscutter.net.proto.RoutePointOuterClass.RoutePoint;
import emu.grasscutter.scripts.data.SceneGadget;
import emu.grasscutter.scripts.data.ScenePointArray;
import java.util.*;
import lombok.*;

/**
 * A platform route built from a scene point array ({@code scene{N}_point_array.json}).
 *
 * <p>Rotating-cube puzzles never move a gadget: they call {@code SetPlatformPointArray} with the
 * rotation array and a point id, and the client is expected to play that point's authored rotation.
 * The route previously carried only the array id, so the notify had no geometry and nothing
 * happened; it now carries the point, anchored on the cube and stating the pose the turn ends in.
 */
public class PointArrayRoute extends BaseRoute {

    @Getter @Setter int currentPoint;
    @Getter @Setter int pointArrayId;
    @Getter @Setter int routeType;
    @Getter @Setter boolean turnMode;

    /**
     * Orientation the turn-mode points have turned the platform to; {@code null} until the first
     * turn. Every selection replays a single point relative to this, so {1} is always "another 90
     * degrees" and never "face the same way again".
     */
    @Getter private Position turnRotation;

    /**
     * How a {@code turn_mode} rotation is handed to the client. The client in use ignores the
     * authored axis speed, so the default states the pose the cube should end up facing; {@code
     * /lqprobe} switches the encoding while the cube is under test.
     */
    @Getter @Setter
    private static volatile ScenePointArray.Point.RotationMode turnRotationMode =
            ScenePointArray.Point.RotationMode.TARGET_ROTATION;

    /**
     * Whether a finished turn re-states the cube's pose as a fresh appear. The client here does not
     * turn the cubes from the route data, so the applied pose has to be pushed as a transform.
     */
    @Getter @Setter private static volatile boolean turnRefreshesEntity = true;

    /**
     * Probe only: play the turn a metre away from the cube. Distance gives the client a move to
     * interpolate, which is the other way a client can be made to apply a point's rotation.
     */
    @Getter @Setter private static volatile boolean turnWalksAway = false;

    /** Resolved points, in the order the client should walk them. */
    @Getter private List<RoutePoint> points = new ArrayList<>();

    public PointArrayRoute(SceneGadget gadget) {
        super(gadget);
    }

    public PointArrayRoute(
            Position startRot, boolean startRoute, boolean isActive, int pointArrayId) {
        super(startRot, startRoute, isActive);
        this.pointArrayId = pointArrayId;
    }

    /**
     * Installs a new point selection.
     *
     * <p>{@code pointIds} is the list of authored points to play, in order: the cubes pass {@code {1}}
     * for another 90 degrees and {@code {2}}/{@code {3}} for their authored 180/270 start, and each
     * point carries its own rotation speed.
     *
     * <p>{@code turnAnchor} is the gadget's own position and must be passed for {@code turn_mode}
     * rotations. The client we talk to ignores the script's {@code turn_mode} flag and treats every
     * route point as an absolute move: replaying point 1 of array {@code 322000031} verbatim put the
     * Watatsumi cubes at that array's own site (-2386, 251, -4413) instead of turning them in place,
     * which is also why they looked missing. Anchoring the points on the gadget makes the
     * translation a no-op and leaves only the rotation, which is then carried as the pose the turn
     * ends in (see {@link #turnRotationMode}).
     */
    public synchronized void apply(
            ScenePointArray array,
            int[] pointIds,
            int routeType,
            boolean turnMode,
            Position turnAnchor) {
        this.routeType = routeType;
        this.turnMode = turnMode;
        this.currentPoint =
                pointIds != null && pointIds.length > 0 ? pointIds[pointIds.length - 1] : 0;
        if (array == null) {
            this.points = new ArrayList<>();
            return;
        }

        this.pointArrayId = array.getPointArrayId();
        if (!turnMode || turnAnchor == null) {
            // Moving platforms keep the authored coordinates: only a turn is played in place.
            this.points = array.toProtoPoints(pointIds, null);
            return;
        }

        if (this.turnRotation == null) {
            // The authored rotation of the gadget is where the platform starts facing; the create
            // trigger's 90/180/270 turn is played from there.
            this.turnRotation =
                    this.getStartRot() != null ? new Position(this.getStartRot()) : new Position();
        }
        this.points =
                array.toProtoPoints(
                        pointIds,
                        this.turnAnchor(turnAnchor),
                        this.turnRotation,
                        turnRotationMode);
    }

    /** The spot a turn is played at: the cube itself, or a metre beside it while probing. */
    private Position turnAnchor(Position gadgetPosition) {
        if (!turnWalksAway) return gadgetPosition;
        return new Position(
                gadgetPosition.getX() + 1f, gadgetPosition.getY(), gadgetPosition.getZ());
    }

    /**
     * Keeps the resting pose on the turn that was just played. The stop notify and a later appear
     * both carry {@code start_rot}, so without this the cube would snap back to its authored facing
     * as soon as the rotation finished.
     */
    public synchronized void settleTurnRotation() {
        if (this.turnRotation != null) this.setStartRot(new Position(this.turnRotation));
    }

    /** Installs a selection that plays at the authored coordinates (non-{@code turn_mode} use). */
    public synchronized void apply(
            ScenePointArray array, int[] pointIds, int routeType, boolean turnMode) {
        this.apply(array, pointIds, routeType, turnMode, null);
    }

    /** Seconds the whole selection takes; used to fire the authored reach event. */
    public synchronized double getSeconds() {
        double total = 0d;
        for (val point : this.points) {
            total += point.getTime() > 0f ? point.getTime() : 1d;
        }
        return total;
    }

    @Override
    public PlatformInfoOuterClass.PlatformInfo.Builder toProto() {
        // Never downgrade a point-array gadget to MOVING_PLATFORM_NONE. The rotating cubes
        // (70330081/70330083, GadgetExcel type "Platform") are only instantiated by the client when
        // the entity advertises itself as a route platform; with NONE the cube never appeared (the
        // pedestal 70330084 and the slab 70330085 are ordinary gadgets and did), so there was
        // nothing visible - and therefore nothing hittable - at the puzzle site. The idle state
        // (no array installed yet) still has to answer with the ROUTE type and an empty route.
        val routeBuilder = Route.newBuilder().setRouteType(this.routeType);
        if (!this.points.isEmpty()) {
            routeBuilder.addAllRoutePoints(this.points);
        }

        val result =
                super.toProto()
                        .setMovingPlatformType(
                                MovingPlatformType.MovingPlatformType_MOVING_PLATFORM_ROUTE)
                        .setRouteId(this.pointArrayId)
                        .setPointId(this.currentPoint)
                        .setRoute(routeBuilder.build());

        // An idle cube has no geometry to walk, and BaseRoute's defaults claim the route is already
        // running (isStarted/isActive = start_route = true, startSceneTime = 0). The client then
        // drives the platform from a route with zero points and an epoch start time instead of
        // leaving it on its motion/spawn transform, which is why the cubes stayed invisible even
        // after the type was fixed. Report an idle route as not started; ScriptLib's
        // SetPlatformPointArray installs the points and starts it (its own start notify follows).
        if (this.points.isEmpty()) {
            result.setIsStarted(false).setIsActive(false);
        }

        return result;
    }
}

