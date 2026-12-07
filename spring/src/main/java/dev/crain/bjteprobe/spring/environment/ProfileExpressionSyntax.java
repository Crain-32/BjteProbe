package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * A row of the {@code profileExpressionSyntax} relation: how this Framework's {@code ProfilesParser} reads a profile
 * expression ({@code @Profile}, {@code spring.config.activate.on-profile}). Framework 7.1 made the parser refuse what
 * it used to guess at (checked against the {@code spring-core} sources of 6.2.19 and 7.1.0, and by running
 * {@code Profiles.of} on 5.3.31, 6.2.19, 7.0.11 and 7.1.0).
 */
public enum ProfileExpressionSyntax {
    /**
     * Framework 5.3 to 7.0: a missing operator is {@code |} ({@code (a)(b)} is {@code a | b}), a profile name may hold
     * spaces ({@code a b}), a dangling or doubled operator is ignored ({@code a &}, {@code a & & b}), unbalanced
     * parentheses are closed or dropped, and {@code !} negates only the next name or group, dropping what follows it
     * within that negation ({@code !!a & b} is {@code !b}).
     */
    LENIENT,
    /**
     * Framework 7.1 and later: operands and operators must alternate (a doubled one is allowed: {@code a & & b} is
     * {@code a & b}), parentheses must balance, a name has no whitespace, and {@code !!a & b} is {@code a & b}.
     */
    STRICT;

    /** The newest reading, for expressions read without a scan. */
    public static final ProfileExpressionSyntax LATEST = STRICT;

    public static final EntityType<ProfileExpressionSyntax> TYPE = EntityType.of("ProfileExpressionSyntax", ProfileExpressionSyntax.class,
            ProfileExpressionSyntax::name);
    public static final Attr<ProfileExpressionSyntax, String> READING = TYPE.attr("reading", Prim.STRING, ProfileExpressionSyntax::name);
}
