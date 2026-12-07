package dev.crain.bjteprobe.code.annotations;

import dev.crain.bjteprobe.code.TypeName;
import java.util.List;

/**
 * The parts of annotation merging that belong to the framework and its version rather than to the JVM.
 *
 * @param aliasFor            the alias annotation (such as {@code com.acme.AliasFor})
 * @param ignoredPrefixes     annotations never followed or reported: the framework's "plain" filter
 *                            ({@code java.lang.}, {@code com.acme.lang.})
 * @param conventionOverrides whether a meta-annotation attribute takes the value of a same-named root attribute
 *                            without {@code @AliasFor} (not {@code value}): a rule a framework may have in some
 *                            versions and drop in later ones
 */
public record MergeRules(TypeName aliasFor, List<String> ignoredPrefixes, boolean conventionOverrides) {
    public MergeRules {
        ignoredPrefixes = List.copyOf(ignoredPrefixes);
    }

    boolean ignores(TypeName type) {
        return ignoredPrefixes.stream().anyMatch(prefix -> type.binaryName().startsWith(prefix));
    }
}
