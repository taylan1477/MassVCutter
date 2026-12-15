package io.github.taylan1477.massvideocutter;

import io.github.taylan1477.massvideocutter.cli.CliOptions;
import io.github.taylan1477.massvideocutter.cli.HeadlessCliRunner;

/**
 * Application entry point routing CLI invocations directly to {@link HeadlessCliRunner}
 * without initializing JavaFX, or launching the desktop GUI when invoked with no CLI flags.
 */
public class Launcher {
    public static void main(String[] args) {
        if (CliOptions.isCliInvocation(args)) {
            int exitCode = new HeadlessCliRunner().execute(args);
            if (exitCode != 0) {
                System.exit(exitCode);
            }
            return;
        }
        Main.main(args);
    }
}
