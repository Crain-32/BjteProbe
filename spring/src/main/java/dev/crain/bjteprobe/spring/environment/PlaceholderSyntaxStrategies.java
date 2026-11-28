package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import java.util.List;

/**
 * The two generations of placeholder parsing, split where Framework 6.2 introduced {@code PlaceholderParser}; see
 * {@link PlaceholderSyntax} for the rules and the evidence.
 */
public final class PlaceholderSyntaxStrategies {
    private static final String PLACEHOLDER_PARSER_SINCE = "6.2";

    /** Framework 5.3 to 6.1: {@code PropertyPlaceholderHelper.parseStringValue}. */
    public static final FactStrategy PROPERTY_PLACEHOLDER_HELPER = FactStrategy.of("placeholders.property-placeholder-helper",
            Applicability.inRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.below(PLACEHOLDER_PARSER_SINCE)),
            List.of(ConfigFacts.PLACEHOLDER_SYNTAX),
            extraction -> extraction.add(ConfigFacts.PLACEHOLDER_SYNTAX, Fact.of(PlaceholderSyntax.PROPERTY_PLACEHOLDER_HELPER)));

    /** Framework 6.2 and later: {@code PlaceholderParser}. */
    public static final FactStrategy PLACEHOLDER_PARSER = FactStrategy.of("placeholders.placeholder-parser",
            Applicability.inRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.atLeast(PLACEHOLDER_PARSER_SINCE)),
            List.of(ConfigFacts.PLACEHOLDER_SYNTAX),
            extraction -> extraction.add(ConfigFacts.PLACEHOLDER_SYNTAX, Fact.of(PlaceholderSyntax.PLACEHOLDER_PARSER)));

    private PlaceholderSyntaxStrategies() {
    }
}
