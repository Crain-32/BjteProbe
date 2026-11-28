package dev.crain.bjteprobe.spring.spel;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import java.util.List;

/**
 * The SpEL rules of each Framework version range, split where a rule changed; see {@link SpelSyntax} for the rules
 * and the evidence. 6.0.0 to 6.0.7 had no length limit although 5.3.27 did, so two ranges share each of the first two
 * rule sets.
 */
public final class SpelSyntaxStrategies {
    /** Framework before 5.3.27. */
    public static final FactStrategy FRAMEWORK_5_3 = of("spel.framework-5.3", VersionRange.below("5.3.27"), SpelSyntax.NO_LENGTH_LIMIT);
    /** Framework 5.3.27 to 5.3.x. */
    public static final FactStrategy FRAMEWORK_5_3_27 = of("spel.framework-5.3.27", VersionRange.between("5.3.27", "6.0"),
            SpelSyntax.LENGTH_LIMIT);
    /** Framework 6.0.0 to 6.0.7. */
    public static final FactStrategy FRAMEWORK_6_0 = of("spel.framework-6.0", VersionRange.between("6.0", "6.0.8"), SpelSyntax.NO_LENGTH_LIMIT);
    /** Framework 6.0.8 to 6.0.x. */
    public static final FactStrategy FRAMEWORK_6_0_8 = of("spel.framework-6.0.8", VersionRange.between("6.0.8", "6.1"), SpelSyntax.LENGTH_LIMIT);
    /** Framework 6.1.0 to 6.1.14. */
    public static final FactStrategy FRAMEWORK_6_1 = of("spel.framework-6.1", VersionRange.between("6.1", "6.1.15"), SpelSyntax.UNICODE_NAMES);
    /** Framework 6.1.15 to 6.1.x. */
    public static final FactStrategy FRAMEWORK_6_1_15 = of("spel.framework-6.1.15", VersionRange.between("6.1.15", "6.2"),
            SpelSyntax.PARSE_EXCEPTIONS);
    /** Framework 6.2 and later. */
    public static final FactStrategy FRAMEWORK_6_2 = of("spel.framework-6.2", VersionRange.atLeast("6.2"), SpelSyntax.DOTTED_INDEX);

    public static final List<FactStrategy> ALL = List.of(FRAMEWORK_5_3, FRAMEWORK_5_3_27, FRAMEWORK_6_0, FRAMEWORK_6_0_8, FRAMEWORK_6_1,
            FRAMEWORK_6_1_15, FRAMEWORK_6_2);

    private SpelSyntaxStrategies() {
    }

    private static FactStrategy of(String id, VersionRange range, SpelSyntax syntax) {
        return FactStrategy.of(id, Applicability.inRange(SpringComponents.SPRING_FRAMEWORK, range), List.of(SpelFacts.SPEL_SYNTAX),
                extraction -> extraction.add(SpelFacts.SPEL_SYNTAX, Fact.of(syntax)));
    }
}
