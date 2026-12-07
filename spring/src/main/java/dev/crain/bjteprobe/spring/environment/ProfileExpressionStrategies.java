package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import java.util.List;

/** The two generations of profile expression parsing, split where Framework 7.1 made {@code ProfilesParser} strict. */
public final class ProfileExpressionStrategies {
    private static final String STRICT_SINCE = "7.1";

    /** Framework 5.3 to 7.0: {@link ProfileExpressionSyntax#LENIENT}. */
    public static final FactStrategy LENIENT = FactStrategy.of("profile-expressions.lenient",
            Applicability.inRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.below(STRICT_SINCE)),
            List.of(ConfigFacts.PROFILE_EXPRESSION_SYNTAX),
            extraction -> extraction.add(ConfigFacts.PROFILE_EXPRESSION_SYNTAX, Fact.of(ProfileExpressionSyntax.LENIENT)));

    /** Framework 7.1 and later: {@link ProfileExpressionSyntax#STRICT}. */
    public static final FactStrategy STRICT = FactStrategy.of("profile-expressions.strict",
            Applicability.inRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.atLeast(STRICT_SINCE)),
            List.of(ConfigFacts.PROFILE_EXPRESSION_SYNTAX),
            extraction -> extraction.add(ConfigFacts.PROFILE_EXPRESSION_SYNTAX, Fact.of(ProfileExpressionSyntax.STRICT)));

    private ProfileExpressionStrategies() {
    }
}
