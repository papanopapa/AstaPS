package emu.grasscutter.scripts.data;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.game.entity.gadget.platform.PointArrayRoute;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.net.proto.MovingPlatformTypeOuterClass.MovingPlatformType;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Covers the point array data that the rotating-cube puzzles rotate through. */
final class ScenePointArrayProtoTest {

    private static ScenePointArray cubeArray() {
        var array = new ScenePointArray();
        array.setPointArrayId(322000031);
        array.setPlatformPointList(List.of(point(1, 90f), point(2, 180f), point(3, 270f)));
        return array;
    }

    /** The pose maths wraps into (-180, 180], so compare a full turn modulo 360. */
    private static void assertAngle(float expected, float actual) {
        float delta = (((expected - actual) % 360f) + 540f) % 360f - 180f;
        assertEquals(0f, delta, 1e-2f);
    }

    private static ScenePointArray.Point point(int pointId, float rotSpeed) {
        var point = new ScenePointArray.Point();
        point.setPointId(pointId);
        point.setPosition(new Position(-2386.6f, 251.4f, -4412.7f));
        point.setRotation(new Position());
        point.setRotAxis(new Position(0f, 1f, 0f));
        point.setRotSpeed(rotSpeed);
        point.setTime(1f);
        point.setArriveRange(2f);
        point.setReachEvent(true);
        return point;
    }

    @Test
    @DisplayName("only the requested point is played, so a 180 start is not a 270 turn")
    void requestedPointsArePlayedAsAuthored() {
        var points = cubeArray().toProtoPoints(new int[] {2});

        assertEquals(1, points.size());
        var point = points.get(0);
        assertEquals(180f, point.getAxisSpeed().getW(), 1e-6);
        assertEquals(0f, point.getAxisSpeed().getX(), 1e-6);
        assertEquals(1f, point.getAxisSpeed().getY(), 1e-6);
        assertEquals(1f, point.getTime(), 1e-6);
        assertTrue(point.getHasReachEvent());
        assertEquals(2f, point.getArriveRange(), 1e-6);
    }

    @Test
    @DisplayName("an empty selection plays the whole array")
    void emptySelectionPlaysEveryPoint() {
        assertEquals(3, cubeArray().toProtoPoints(null).size());
        assertEquals(3, cubeArray().toProtoPoints(new int[0]).size());
    }

    @Test
    @DisplayName("unknown point ids are dropped instead of becoming empty points")
    void unknownPointIdIsDropped() {
        assertTrue(cubeArray().toProtoPoints(new int[] {99}).isEmpty());
    }

    @Test
    @DisplayName("an idle point-array cube still advertises itself as a route platform")
    void idleRouteKeepsPlatformType() {
        // The cubes are Platform prefabs: the client only instantiates them (so they can be seen and
        // hit) when the entity claims the ROUTE type, even before any array has been installed.
        var gadget = new SceneGadget();
        gadget.rot = new Position(0f, 90f, 0f);
        var route = new PointArrayRoute(gadget);

        var proto = route.toProto().build();

        assertEquals(
                MovingPlatformType.MovingPlatformType_MOVING_PLATFORM_ROUTE,
                proto.getMovingPlatformType());
        assertEquals(0, proto.getRouteId());
        assertEquals(0, proto.getRoute().getRoutePointsCount());
    }

    @Test
    @DisplayName("an idle route is not reported as running until a point array is installed")
    void idleRouteIsNotStarted() {
        // BaseRoute defaults isStarted/isActive to the gadget's start_route (true) with
        // startSceneTime 0. A platform that claims to be walking a route with no points is left
        // without a usable transform by the client, which is what kept the cubes invisible.
        var gadget = new SceneGadget();
        gadget.rot = new Position(0f, 90f, 0f);
        var route = new PointArrayRoute(gadget);

        var proto = route.toProto().build();

        assertFalse(proto.getIsStarted());
        assertFalse(proto.getIsActive());

        // Once ScriptLib installs the selection the route reports the running state again.
        route.apply(cubeArray(), new int[] {1}, 0, true);
        route.setStarted(true);
        route.setActive(true);
        var running = route.toProto().build();
        assertTrue(running.getIsStarted());
        assertTrue(running.getIsActive());
        assertEquals(1, running.getRoute().getRoutePointsCount());
    }

    @Test
    @DisplayName("the platform notify carries the route geometry and the point it stops on")
    void routeCarriesGeometry() {
        var route = new PointArrayRoute(new Position(), false, false, 0);
        route.apply(cubeArray(), new int[] {3}, 0, true);

        var proto = route.toProto().build();

        assertEquals(322000031, proto.getRouteId());
        assertEquals(3, proto.getPointId());
        assertEquals(
                MovingPlatformType.MovingPlatformType_MOVING_PLATFORM_ROUTE,
                proto.getMovingPlatformType());
        assertEquals(1, proto.getRoute().getRoutePointsCount());
        assertEquals(270f, proto.getRoute().getRoutePoints(0).getAxisSpeed().getW(), 1e-6);
        assertEquals(1d, route.getSeconds(), 1e-6);
    }

    @Test
    @DisplayName("a turn-mode rotation plays on the gadget instead of walking to the array's site")
    void turnModeAnchorsThePointsOnTheGadget() {
        // The client ignores the script's turn_mode flag and treats each route point as an absolute
        // move, so replaying point 1 of array 322000031 verbatim sent the Watatsumi cubes to that
        // array's own coordinates (-2386, 251, -4413). They have to stay on the cube.
        var cube = new Position(-3900.918f, 202.774f, -1056.344f);
        var route = new PointArrayRoute(new Position(), false, false, 0);

        route.apply(cubeArray(), new int[] {1}, 0, true, cube);

        var point = route.toProto().build().getRoute().getRoutePoints(0);
        assertEquals(cube.getX(), point.getPosition().getX(), 1e-6);
        assertEquals(cube.getY(), point.getPosition().getY(), 1e-6);
        assertEquals(cube.getZ(), point.getPosition().getZ(), 1e-6);
        // Only the orientation is left to the point; a stated pose is not an axis speed.
        assertEquals(0f, point.getAxisSpeed().getW(), 1e-6);
        assertEquals(1f, point.getTime(), 1e-6);
    }

    @Test
    @DisplayName("a turn states the pose the cube ends up facing, one 90 degree step at a time")
    void turnModeStatesThePose() {
        // The client here will not turn a cube from the authored axis and speed, so the turn is
        // stated as the orientation it ends in. Each selection is a single point, so the route has
        // to carry the facing forward or every hit would pose the cube the same way.
        var cube = new Position(-3900.918f, 202.774f, -1056.344f);
        var route = new PointArrayRoute(new Position(0f, 11.092f, 0f), false, false, 0);

        route.apply(cubeArray(), new int[] {1}, 0, true, cube);
        var first = route.toProto().build().getRoute().getRoutePoints(0);
        assertAngle(101.092f, first.getRotation().getY());
        assertEquals(0f, first.getRotation().getX(), 1e-6);

        route.apply(cubeArray(), new int[] {1}, 0, true, cube);
        var second = route.toProto().build().getRoute().getRoutePoints(0);
        assertAngle(191.092f, second.getRotation().getY());

        // The pose it ends in becomes the route's resting rotation, so the stop notify and a later
        // appear both keep the cube where the turn left it.
        route.settleTurnRotation();
        assertAngle(191.092f, route.getStartRot().getY());
    }

    @Test
    @DisplayName("the authored axis and speed stay available for the probe")
    void authoredEncodingIsStillSelectable() {
        var cube = new Position(-3900.918f, 202.774f, -1056.344f);
        var route = new PointArrayRoute(new Position(), false, false, 0);
        PointArrayRoute.setTurnRotationMode(ScenePointArray.Point.RotationMode.AXIS_SPEED);
        try {
            route.apply(cubeArray(), new int[] {1}, 0, true, cube);
            var point = route.toProto().build().getRoute().getRoutePoints(0);
            assertEquals(90f, point.getAxisSpeed().getW(), 1e-6);
            assertEquals(1f, point.getAxisSpeed().getY(), 1e-6);
        } finally {
            PointArrayRoute.setTurnRotationMode(ScenePointArray.Point.RotationMode.TARGET_ROTATION);
        }
    }

    @Test
    @DisplayName("turning a cube does not turn a moving platform's authored coordinates away")
    void movingPlatformsKeepTheirAuthoredPoints() {
        var cube = new Position(-3900.918f, 202.774f, -1056.344f);
        var route = new PointArrayRoute(new Position(), false, false, 0);

        route.apply(cubeArray(), new int[] {1}, 0, false, cube);

        var point = route.toProto().build().getRoute().getRoutePoints(0);
        assertEquals(-2386.6f, point.getPosition().getX(), 1e-3);
        assertEquals(251.4f, point.getPosition().getY(), 1e-3);
    }
}
