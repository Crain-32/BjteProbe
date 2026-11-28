package dev.crain.bjteprobe.spring.grammar;

import static dev.crain.bjteprobe.spring.grammar.AuthorityState.GRANTED_AUTHORITIES;
import static dev.crain.bjteprobe.spring.grammar.AuthorityState.HIERARCHY;
import static dev.crain.bjteprobe.spring.grammar.AuthorityState.HIERARCHY_BUILDER;
import static dev.crain.bjteprobe.spring.grammar.AuthorityState.IMPLIED_ROLES;
import static dev.crain.bjteprobe.spring.grammar.AuthorityState.JWT_CONVERTER;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Call;
import dev.crain.bjteprobe.dataflow.grammar.Grammar;
import dev.crain.bjteprobe.dataflow.grammar.Unrecognised;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.spring.grammar.AuthorityEffect.Hierarchy;
import dev.crain.bjteprobe.spring.grammar.AuthorityEffect.Implies;
import dev.crain.bjteprobe.spring.grammar.AuthorityEffect.Role;
import dev.crain.bjteprobe.spring.grammar.AuthorityEffect.RolePrefix;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.List;
import java.util.Optional;

/**
 * The objects that decide a request's authorities, as a grammar over their calls, traced into {@code trace} as grammar
 * {@code authority}: a JwtGrantedAuthoritiesConverter's setters, a JwtAuthenticationConverter's, a RoleHierarchyImpl's
 * text ({@code setHierarchy}, the static {@code fromHierarchy}) and its builder
 * ({@code withDefaultRolePrefix().role("ADMIN").implies("USER").build()}). A call on such a value starts a trace (the
 * value is a root), so a setter written as a statement ({@code converter.setAuthorityPrefix("ROLE_")}) is a step like a
 * chained call. Which setters a version has is in their symbols.
 *
 * <p>Calls a state doesn't recognise follow keepSelf, else opaque, as the security grammars do: a builder method that
 * returns the builder keeps it, and anything else ({@code converter.convert(jwt)}) is opaque, which loses nothing
 * unless something is called on it.
 *
 * <p>The attributes, readings of the effects: {@code object}, {@code value}, {@code implied}, {@code valueType} and
 * {@code valueObject}. The rest of a step is {@link TraceStep}'s own: {@code method}, {@code index}, {@code depth},
 * {@code location}, {@code state}, {@code call}, {@code kind} and {@code effect}; whether a value is a constant is
 * whether {@code value} has one, and a value that isn't a literal is in {@code args}. A hierarchy's edges are the
 * {@code edge} navigation the security area gives {@code trace}'s steps.
 */
public final class AuthorityGrammar {
    /** What {@code withDefaultRolePrefix()} prefixes roles with: 6.3.0 and 7.2.0 (javap: ldc "ROLE_"). */
    static final String DEFAULT_ROLE_PREFIX = "ROLE_";

    public static final TraceGrammar<AuthorityState, AuthorityEffect> GRAMMAR = TraceGrammar.of(grammar());

    /**
     * Every step: where the object it configures was made, the {@code new} or the static factory (a builder's steps
     * share their factory's); no value when the code doesn't show it. {@code jwtAuthenticationConverter(..)}'s
     * {@code argObject} on {@code httpSecurity}, and {@code valueObject} here, are the same kind of location, so
     * {@code ==} joins a chain's converter, and a converter's authorities converter, with their own setters.
     */
    public static final Attr<TraceStep<AuthorityEffect>, Location> OBJECT = GRAMMAR.attr("object", Builtins.LOCATION,
            effect -> effect.object().map(TraceStep::location).orElse(null));
    /**
     * {@code Set}, {@code Hierarchy}, {@code RolePrefix} and {@code Role}: the value given, as a literal the code fixes (a
     * string, number or boolean constant, or a static field's name); {@code withDefaultRolePrefix()} is {@code ROLE_}. No
     * value when the code doesn't fix it ({@code args} shows it then), and none on {@code Implies} ({@code implied}).
     */
    public static final Attr<TraceStep<AuthorityEffect>, String> VALUE = GRAMMAR.attr("value", Prim.STRING, effect -> switch (effect) {
        case AuthorityEffect.Set set -> literal(set.value());
        case Hierarchy hierarchy -> Readings.text(hierarchy.text());
        case RolePrefix prefix -> prefix.text();
        case Role role -> Readings.text(role.role());
        case Implies ignored -> null;
    });
    /** {@code Implies}: the roles implied, as written (without the builder's prefix); no value when one isn't a string constant. */
    public static final Attr<TraceStep<AuthorityEffect>, List<String>> IMPLIED = GRAMMAR.attr("implied", ListType.of(Prim.STRING),
            effect -> effect instanceof Implies implies ? Readings.texts(implies.implied()) : null);
    /** {@code Set}: the class its argument shows (constructed, a factory's declared result, a parameter's declared type). */
    public static final Attr<TraceStep<AuthorityEffect>, TypeName> VALUE_TYPE = GRAMMAR.attr("valueType", CodeTypes.TYPE,
            effect -> effect instanceof AuthorityEffect.Set set ? set.valueType().orElse(null) : null);
    /** {@code Set}: where its argument was made, as {@code object} says it ({@code new JwtGrantedAuthoritiesConverter()}). */
    public static final Attr<TraceStep<AuthorityEffect>, Location> VALUE_OBJECT = GRAMMAR.attr("valueObject", Builtins.LOCATION,
            effect -> effect instanceof AuthorityEffect.Set set ? set.valueObject().map(TraceStep::location).orElse(null) : null);

    private AuthorityGrammar() {
    }

    private static Grammar<AuthorityState, AuthorityEffect> grammar() {
        Grammar.Builder<AuthorityState, AuthorityEffect> g = Grammar.builder("authority", AuthorityState.class, AuthorityEffect.class);
        g.root(SpringSecurity.JWT_GRANTED_AUTHORITIES_CONVERTER, GRANTED_AUTHORITIES);
        g.root(SpringSecurity.JWT_AUTHENTICATION_CONVERTER, JWT_CONVERTER);
        g.root(SpringSecurity.ROLE_HIERARCHY_IMPL, HIERARCHY);
        g.root(SpringSecurity.ROLE_HIERARCHY_BUILDER, HIERARCHY_BUILDER);
        g.root(SpringSecurity.ROLE_HIERARCHY_IMPLIED_ROLES, IMPLIED_ROLES);

        // JWT converters: their setters, which a version has or hasn't (setAuthoritiesClaimDelimiter, setJwtPrincipalConverter).
        g.from(GRANTED_AUTHORITIES).on(SpringSecurity.GRANTED_AUTHORITIES_SETTERS).stays(GRANTED_AUTHORITIES).effect(AuthorityGrammar::set);
        g.from(JWT_CONVERTER).on(SpringSecurity.JWT_CONVERTER_SETTERS).stays(JWT_CONVERTER).effect(AuthorityGrammar::set);

        // Role hierarchies: the text, given to setHierarchy (until 7.0) or fromHierarchy (6.3 on), or the builder (6.3 on).
        g.from(HIERARCHY).on(SpringSecurity.SET_HIERARCHY).stays(HIERARCHY).effect(call -> new Hierarchy(call.args().getFirst(), object(call)));
        g.factory().on(SpringSecurity.FROM_HIERARCHY).stays(HIERARCHY).effect(call -> new Hierarchy(call.args().getFirst(), object(call)));
        g.factory().on(SpringSecurity.WITH_DEFAULT_ROLE_PREFIX).stays(HIERARCHY_BUILDER).effect(call -> new RolePrefix(Optional.empty(), object(call)));
        g.factory().on(SpringSecurity.WITH_ROLE_PREFIX).stays(HIERARCHY_BUILDER).effect(call -> new RolePrefix(call.arg(0), object(call)));
        g.from(HIERARCHY_BUILDER).on(SpringSecurity.HIERARCHY_ROLE).stays(IMPLIED_ROLES).effect(call -> new Role(call.args().getFirst(), object(call)));
        g.from(IMPLIED_ROLES).on(SpringSecurity.HIERARCHY_IMPLIES).stays(HIERARCHY_BUILDER).effect(AuthorityGrammar::implies);
        g.from(HIERARCHY_BUILDER).on(SpringSecurity.HIERARCHY_BUILD).stays(HIERARCHY);

        return g.unrecognised(state -> Unrecognised.keepSelf(Unrecognised.opaque(state))).build();
    }

    /** A setter: its argument, the class it shows, and where it was made. */
    private static AuthorityEffect.Set set(Call call) {
        Val value = call.args().getFirst();
        return new AuthorityEffect.Set(call.name(), value, Readings.typeOf(value, call.invocation().site()), Readings.madeAt(value), object(call));
    }

    /** {@code implies(..)}: the role from the {@code role(..)} call it is made on, and the prefix from the builder's factory. */
    private static Implies implies(Call call) {
        Optional<Val> receiver = call.invocation().receiver();
        Optional<Val> role = receiver.filter(value -> value instanceof Val.Call made && made.args().size() == 1).map(value -> ((Val.Call) value).args().getFirst());
        return new Implies(role, call.spread(), receiver.flatMap(AuthorityGrammar::prefix), object(call));
    }

    /** The prefix of the builder a value was built from: its factory's ({@code withRolePrefix(..)}), followed back through its calls. */
    private static Optional<String> prefix(Val value) {
        if (!(value instanceof Val.Call made)) {
            return Optional.empty();
        }
        if (made.receiver().isPresent()) {
            return prefix(made.receiver().get());
        }
        if (calls(made, SpringSecurity.WITH_DEFAULT_ROLE_PREFIX)) {
            return Optional.of(DEFAULT_ROLE_PREFIX);
        }
        if (calls(made, SpringSecurity.WITH_ROLE_PREFIX) && made.args().size() == 1) {
            return Optional.ofNullable(Readings.text(made.args().getFirst()));
        }
        return Optional.empty();
    }

    /** Whether {@code made} calls one of {@code method}'s spellings on one of its owner's. */
    private static boolean calls(Val.Call made, Symbol.MethodSym method) {
        return Readings.is(made.method().owner(), method.owner())
                && method.candidates().stream().map(Candidate::name).anyMatch(made.method().name()::equals);
    }

    /**
     * Where the object {@code call} configures was made: a static factory's call itself, else its receiver's origin,
     * followed back through the calls on it (a builder's {@code role(..)} and {@code implies(..)} are calls on what its
     * factory made).
     */
    private static Optional<Site> object(Call call) {
        Optional<Val> receiver = call.invocation().receiver();
        if (receiver.isEmpty()) {
            return Optional.of(call.invocation().site());
        }
        Val value = receiver.get();
        while (value instanceof Val.Call made && made.receiver().isPresent()) {
            value = made.receiver().get();
        }
        return Readings.madeAt(value);
    }

    /** A value as a literal the code fixes; null otherwise. */
    private static String literal(Val value) {
        List<String> literals = Readings.literals(List.of(value));
        return literals == null ? null : literals.getFirst();
    }
}
