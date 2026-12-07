package dev.crain.bjteprobe.code.input;

import dev.crain.bjteprobe.core.Platform;
import java.util.Optional;

/**
 * Detects the platform a scanned input runs on: the components and versions a domain recognises, the classes on its
 * classpath, and whether its libraries are complete. A domain registers one in
 * {@code META-INF/services/dev.crain.bjteprobe.code.input.PlatformDetector} (spring's wraps
 * {@code SpringPlatform.detect}), and a front end that builds scans finds them with {@link PlatformDetectors#detect},
 * knowing nothing of the domain: platform detection is an engine SPI that the Spring domain registers and the cli loads
 * with {@link java.util.ServiceLoader}.
 *
 * <p>It lives in {@code code}, beside {@link Input} and {@link TypeReferences}, not in {@code core} beside
 * {@link Platform}: {@code core} can't name an {@code Input}, and {@code code} is the nearest module to {@code Platform}
 * that can. How several detectors combine, and what happens with none, is {@link PlatformDetectors}'.
 */
public interface PlatformDetector {
    /**
     * The platform of {@code input}, or empty when this detector doesn't recognise it as one of its own. Called once
     * per scan; {@code references} are the types the input's application classes refer to.
     */
    Optional<Platform> detect(Input input, TypeReferences references);

    /** Which detector wins when several recognise an input: the highest priority, then the class name. */
    default int priority() {
        return 0;
    }
}
