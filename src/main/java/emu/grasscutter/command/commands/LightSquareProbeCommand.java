package emu.grasscutter.command.commands;

import emu.grasscutter.command.*;
import emu.grasscutter.game.entity.gadget.platform.PointArrayRoute;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.scripts.data.ScenePointArray.Point.RotationMode;
import java.util.*;
import picocli.CommandLine;
import picocli.CommandLine.Parameters;

/**
 * Switches how a {@code turn_mode} platform rotation is encoded, for the rotating-cube puzzles.
 *
 * <p>These puzzles turn a cube in place by replaying one point of point array {@code 322000031} per
 * hit. The point only ever carries a rotation, so what the client needs in order to turn is a
 * property of the client: this build's client ignores the authored axis and speed. The encoding is
 * therefore selectable at runtime instead of needing a rebuild per attempt:
 *
 * <ul>
 *   <li>{@code authored} - the axis and speed exactly as the array was authored;
 *   <li>{@code target} - the absolute pose the turn ends in (the default);
 *   <li>{@code delta} - only the pose change, in case the client adds it to the current pose;
 *   <li>{@code speed} - the authored axis and speed in the other speed field.
 * </ul>
 *
 * <p>{@code refresh} states the pose again as a fresh appear once the turn is over, and {@code
 * move} plays the turn a metre beside the cube so there is a move to interpolate. Both exist
 * because a client that will not turn on its own can be posed by the server instead.
 */
@Command(
        label = "lqprobe",
        permission = "player.lqprobe",
        targetRequirement = Command.TargetRequirement.NONE)
public final class LightSquareProbeCommand implements CommandHandler {

    @Override
    public CommandLine createCommandLine(Player sender, Player targetPlayer) {
        var commandLine = new CommandLine(new Args(sender));
        commandLine.setExpandAtFiles(false);
        return commandLine;
    }

    @picocli.CommandLine.Command(name = "lqprobe")
    private static final class Args implements Runnable {
        private final Player sender;

        @Parameters(arity = "0..*", paramLabel = "<rotation|refresh|move> [value]")
        private List<String> args = new ArrayList<>();

        private Args(Player sender) {
            this.sender = sender;
        }

        @Override
        public void run() {
            for (int i = 0; i < this.args.size(); i++) {
                String key = this.args.get(i).toLowerCase(Locale.ROOT);
                String value = i + 1 < this.args.size() ? this.args.get(i + 1).toLowerCase(Locale.ROOT) : "";
                switch (key) {
                    case "rotation" -> {
                        var mode = rotationMode(value);
                        if (mode == null) {
                            CommandOutput.sendMessage(
                                    this.sender,
                                    "Rotation encodings: authored, target, delta, speed.");
                            return;
                        }
                        PointArrayRoute.setTurnRotationMode(mode);
                        i++;
                    }
                    case "refresh" -> {
                        Boolean enabled = flag(value);
                        if (enabled == null) {
                            CommandOutput.sendMessage(this.sender, "refresh takes on or off.");
                            return;
                        }
                        PointArrayRoute.setTurnRefreshesEntity(enabled);
                        i++;
                    }
                    case "move" -> {
                        Boolean enabled = flag(value);
                        if (enabled == null) {
                            CommandOutput.sendMessage(this.sender, "move takes on or off.");
                            return;
                        }
                        PointArrayRoute.setTurnWalksAway(enabled);
                        i++;
                    }
                    default -> {
                        CommandOutput.sendMessage(
                                this.sender,
                                "Usage: /lqprobe [rotation <authored|target|delta|speed>]"
                                        + " [refresh <on|off>] [move <on|off>]");
                        return;
                    }
                }
            }

            CommandOutput.sendMessage(
                    this.sender,
                    "Rotating cubes: rotation="
                            + PointArrayRoute.getTurnRotationMode()
                            + " refresh="
                            + PointArrayRoute.isTurnRefreshesEntity()
                            + " move="
                            + PointArrayRoute.isTurnWalksAway());
        }
    }

    private static RotationMode rotationMode(String value) {
        return switch (value) {
            case "authored", "axis_speed", "axis" -> RotationMode.AXIS_SPEED;
            case "target", "rotation", "target_rotation" -> RotationMode.TARGET_ROTATION;
            case "delta", "rotation_delta" -> RotationMode.ROTATION_DELTA;
            case "speed", "rotation_speed" -> RotationMode.ROTATION_SPEED;
            default -> null;
        };
    }

    private static Boolean flag(String value) {
        return switch (value) {
            case "on", "true", "1" -> true;
            case "off", "false", "0" -> false;
            default -> null;
        };
    }
}
