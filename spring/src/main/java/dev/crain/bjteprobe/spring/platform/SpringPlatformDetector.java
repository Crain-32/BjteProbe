package dev.crain.bjteprobe.spring.platform;

import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.input.PlatformDetector;
import dev.crain.bjteprobe.code.input.TypeReferences;
import dev.crain.bjteprobe.core.Platform;
import java.util.Optional;

/**
 * The Spring domain's {@link PlatformDetector}, registered in {@code META-INF/services}: {@link SpringPlatform#detect}.
 * It recognises every input, Spring or not, as {@code SpringPlatform.detect} always gives a platform (with no Spring
 * component when there is none), so a scan loaded through the SPI is the scan the engine's tests build.
 */
public final class SpringPlatformDetector implements PlatformDetector {
    @Override
    public Optional<Platform> detect(Input input, TypeReferences references) {
        return Optional.of(SpringPlatform.detect(input, references));
    }
}
