package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import java.util.Optional;

/**
 * The {@code STARTUP_REFUSED} diagnostic: a shape in the scanned code or configuration that makes Spring refuse to
 * start the application (or fail creating a bean it needs). The answers still read the code as written, as if it ran;
 * this says it doesn't. An error where the shape is reached for sure, a warning where whether it is depends on what the
 * scan can't decide (a condition, a version), and nothing where it is never reached.
 */
public final class StartupRefused {
    public static final String CODE = "STARTUP_REFUSED";

    private StartupRefused() {
    }

    /**
     * @param reached whether Spring reaches the shape: TRUE, UNKNOWN or FALSE
     * @param what    the shape and where, such as "@Profile() on fixture.startup.NoProfileConfig#noProfile"
     * @param why     what Spring throws, as it says it
     * @param unless  for a warning, what it depends on, such as "if its other conditions hold"
     */
    public static Optional<Diagnostic> of(Tri reached, String what, String why, String unless, Location at) {
        String message = what + " stops the application from starting: " + why;
        return switch (reached) {
            case TRUE -> Optional.of(Diagnostic.error(CODE, message, at));
            case UNKNOWN -> Optional.of(Diagnostic.warning(CODE, message + " (" + unless + ")", at));
            case FALSE -> Optional.empty();
        };
    }
}
