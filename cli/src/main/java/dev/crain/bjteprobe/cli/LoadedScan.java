package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.ClassFileTypeReferences;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.input.PlatformDetectors;
import dev.crain.bjteprobe.code.vocabulary.ClasspathVocabulary;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Vocabulary;
import java.util.Map;

/**
 * A scan built from an opened input, as the spring domain's tests ({@code FixtureScan.of}) and the performance harness
 * ({@code Scans.build}) build theirs: the platform detected from the type references, the class index, the classpath
 * vocabulary, and the scan. Close it to release the input (its open jars and extracted temp files).
 *
 * <p>The loader lives here, in {@code cli}. The platform comes from the engine's
 * {@link dev.crain.bjteprobe.code.input.PlatformDetector} SPI, which the spring domain fills
 * ({@code SpringPlatformDetector}, wrapping {@code SpringPlatform.detect}), so the cli names no domain. How several
 * detectors combine, and what happens with none, is {@link PlatformDetectors}'s.
 */
public record LoadedScan(String name, Input input, Platform platform, CodeIndex index, Vocabulary vocabulary, Scan scan) implements AutoCloseable {
    /** Builds the scan {@code name} over {@code input}; the scan owns the input from here, and closes it if building fails. */
    public static LoadedScan of(String name, Input input) {
        try {
            Platform platform = PlatformDetectors.detect(input, ClassFileTypeReferences.of(input));
            CodeIndex index = ClassFileCodeIndex.of(input);
            Vocabulary vocabulary = new ClasspathVocabulary(platform, index);
            return new LoadedScan(name, input, platform, index, vocabulary, Scan.of(name, platform, vocabulary, Map.of(CodeIndex.class, index)));
        } catch (RuntimeException | Error e) {
            input.close();
            throw e;
        }
    }

    @Override
    public void close() {
        input.close();
    }
}
