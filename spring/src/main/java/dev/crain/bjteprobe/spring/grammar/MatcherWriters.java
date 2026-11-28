package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurityReactive;
import java.util.List;

/**
 * Which library methods can set a security chain's request matcher, by Security version: the library fact behind a
 * read-past's scope. A chain that read past calls none of which is one of these, or can reach one, is partial in every
 * kind of step but its {@code SecurityMatcher}s ({@link GrammarFacts}, {@link ReadPast}).
 *
 * <p><b>{@code matcherWriter}</b>: a row per method name and the class whose instances it is called on. A call may set
 * the chain's request matcher where its name is the row's and the class it is compiled against (its static receiver
 * type) is the row's class, a supertype of it ({@code anyRequest()} through {@code AbstractRequestMatcherRegistry}), or
 * a subtype. javap of {@code spring-security-config}: the field a chain matches with is written only by
 * {@code HttpSecurity.requestMatcher(RequestMatcher)} (5.7, 5.8) and {@code securityMatcher(..)} (5.8 on), and
 * {@code ServerHttpSecurity.securityMatcher(..)}; every library method that may call one of these, followed through the
 * library's own calls with any library override of a virtual call, is one of HttpSecurity's matcher methods, or a
 * method of its matcher configurer ({@code HttpSecurity$RequestMatcherConfigurer}, its own or
 * {@code AbstractRequestMatcherRegistry}'s), or the Kotlin DSLs' {@code securityMatcher}. HttpSecurity's
 * {@code requestMatchers()}/{@code securityMatchers()} hand the configurer out, and their {@code Customizer} forms hand
 * it to application code: they are rows too. The rows are the same in every 5.8 release and in every release from 6.0.0
 * to 7.2.0 (each minor's first and a late patch checked), and in 5.7.0 and 5.7.11.
 *
 * <p><b>{@code chainlessCallback}</b>: a library callback type the library calls with none of a chain's values, so an
 * object of it given to a call the grammar doesn't read can't reach the chain. Only {@code ObjectPostProcessor}: javap of
 * every {@code postProcess} call in {@code spring-security-config} 5.7.11, 6.5.11 and 7.1.2 shows the objects a configurer
 * builds (filters, authorization and authentication managers, providers, entry points, handlers) and, from the
 * configuration classes, the global post-processor's {@code WebSecurity}, never an {@code HttpSecurity}, a configurer or
 * a registry.
 */
public final class MatcherWriters {
    /** Any method of the class: its matcher configurer, whose every matcher method sets the chain's matcher. */
    public static final String ANY = "*";

    /** A row of {@code matcherWriter}. */
    public record MatcherWriter(String grammar, TypeName type, String method, String reason) {
        public static final EntityType<MatcherWriter> TYPE = EntityType.of("MatcherWriter", MatcherWriter.class,
                row -> row.type().binaryName() + "#" + row.method());
        public static final Attr<MatcherWriter, String> GRAMMAR = TYPE.attr("grammar", Prim.STRING, MatcherWriter::grammar);
        public static final Attr<MatcherWriter, TypeName> CLASS = TYPE.attr("type", CodeTypes.TYPE, MatcherWriter::type);
        public static final Attr<MatcherWriter, String> METHOD = TYPE.attr("method", Prim.STRING, MatcherWriter::method);
        public static final Attr<MatcherWriter, String> REASON = TYPE.attr("reason", Prim.STRING, MatcherWriter::reason);

        /** Whether this row names {@code method} (any, for {@link #ANY}). */
        public boolean names(String method) {
            return this.method.equals(ANY) || this.method.equals(method);
        }
    }

    /** A row of {@code chainlessCallback}. */
    public record ChainlessCallback(TypeName type, String reason) {
        public static final EntityType<ChainlessCallback> TYPE = EntityType.of("ChainlessCallback", ChainlessCallback.class,
                row -> row.type().binaryName());
        public static final Attr<ChainlessCallback, TypeName> CLASS = TYPE.attr("type", CodeTypes.TYPE, ChainlessCallback::type);
        public static final Attr<ChainlessCallback, String> REASON = TYPE.attr("reason", Prim.STRING, ChainlessCallback::reason);
    }

    public static final RelationDef<MatcherWriter> MATCHER_WRITER = RelationDef.of("matcherWriter", MatcherWriter.TYPE);
    public static final RelationDef<ChainlessCallback> CHAINLESS_CALLBACK = RelationDef.of("chainlessCallback", ChainlessCallback.TYPE);

    private static final Component SECURITY = SpringComponents.SPRING_SECURITY;
    private static final String HTTP = HttpSecurityGrammar.GRAMMAR.name();
    private static final String REACTIVE = ServerHttpSecurityGrammar.GRAMMAR.name();

    /** 5.7 (5.7.11): {@code requestMatcher} writes; {@code antMatcher}, {@code mvcMatcher}, {@code regexMatcher} call it. */
    static final FactStrategy WRITERS_5_7 = FactStrategy.body("security.matcher-writers.5.7",
            new Applicability.InRange(SECURITY, VersionRange.between("5.7", "5.8")), List.of(MATCHER_WRITER),
            extraction -> {
                http(extraction, "5.7.11", List.of("requestMatcher", "antMatcher", "mvcMatcher", "regexMatcher", "requestMatchers"));
                configurer(extraction, "5.7.11", List.of("antMatchers", "mvcMatchers", "regexMatchers", "requestMatchers", "dispatcherTypeMatchers",
                        "anyRequest"));
                reactive(extraction, "5.7.11");
            });
    /** 5.8 (5.8.0 to 5.8.16): {@code securityMatcher} and {@code securityMatchers} join 5.7's. */
    static final FactStrategy WRITERS_5_8 = FactStrategy.body("security.matcher-writers.5.8",
            new Applicability.InRange(SECURITY, VersionRange.between("5.8", "6.0")), List.of(MATCHER_WRITER),
            extraction -> {
                http(extraction, "5.8.0 to 5.8.16", List.of("securityMatcher", "securityMatchers", "requestMatcher", "antMatcher", "mvcMatcher",
                        "regexMatcher", "requestMatchers"));
                configurer(extraction, "5.8.0 to 5.8.16", List.of("antMatchers", "mvcMatchers", "regexMatchers", "requestMatchers",
                        "dispatcherTypeMatchers", "anyRequest"));
                reactive(extraction, "5.8.0 to 5.8.16");
            });
    /** 6.0 on (6.0.0 to 7.2.0): {@code securityMatcher} and {@code securityMatchers} only. */
    static final FactStrategy WRITERS_6_0 = FactStrategy.body("security.matcher-writers.6.0",
            new Applicability.InRange(SECURITY, VersionRange.atLeast("6.0")), List.of(MATCHER_WRITER),
            extraction -> {
                http(extraction, "6.0.0 to 7.2.0", List.of("securityMatcher", "securityMatchers"));
                configurer(extraction, "6.0.0 to 7.2.0", List.of("requestMatchers", "dispatcherTypeMatchers", "anyRequest"));
                reactive(extraction, "6.0.0 to 7.2.0");
            });
    /** 5.7 on: {@code ObjectPostProcessor}, in each of its two packages where the version has it. */
    static final FactStrategy CALLBACKS = FactStrategy.body("security.chainless-callbacks.5.7",
            new Applicability.InRange(SECURITY, VersionRange.atLeast("5.7")), List.of(CHAINLESS_CALLBACK),
            extraction -> {
                String reason = "the library calls an ObjectPostProcessor with the objects a configurer builds (filters, managers, "
                        + "providers, handlers), never a chain's builder, configurer or registry (javap of every postProcess call, "
                        + "5.7.11, 6.5.11, 7.1.2)";
                for (String name : names(extraction, SpringSecurity.OBJECT_POST_PROCESSOR)) {
                    extraction.add(CHAINLESS_CALLBACK, Fact.of(new ChainlessCallback(TypeName.of(name), reason),
                            new Evidence(reason, Location.member(name, "postProcess"))));
                }
            });

    private MatcherWriters() {
    }

    public static List<RelationDef<?>> relations() {
        return List.of(MATCHER_WRITER, CHAINLESS_CALLBACK);
    }

    public static List<FactStrategy> strategies() {
        return List.of(WRITERS_5_7, WRITERS_5_8, WRITERS_6_0, CALLBACKS);
    }

    private static void http(Extraction extraction, String versions, List<String> methods) {
        for (String type : names(extraction, SpringSecurity.HTTP_SECURITY)) {
            for (String method : methods) {
                row(extraction, HTTP, type, method, "HttpSecurity." + method + " sets the chain's request matcher, or hands out the "
                        + "configurer that does (javap " + versions + ")");
            }
        }
    }

    private static void configurer(Extraction extraction, String versions, List<String> methods) {
        for (String type : names(extraction, SpringSecurity.REQUEST_MATCHER_CONFIGURER)) {
            for (String method : methods) {
                row(extraction, HTTP, type, method, "the chain's matcher configurer's " + method + " sets the chain's request matcher "
                        + "(javap " + versions + ")");
            }
        }
    }

    private static void reactive(Extraction extraction, String versions) {
        for (String type : names(extraction, SpringSecurityReactive.SERVER_HTTP_SECURITY)) {
            row(extraction, REACTIVE, type, "securityMatcher", "ServerHttpSecurity.securityMatcher sets the chain's matcher (javap " + versions + ")");
        }
    }

    private static void row(Extraction extraction, String grammar, String type, String method, String reason) {
        extraction.add(MATCHER_WRITER, Fact.of(new MatcherWriter(grammar, TypeName.of(type), method, reason),
                new Evidence(reason, Location.member(type, method))));
    }

    /** The class names {@code symbol} has at the scan's version; its first candidate's where the scan has none of them. */
    private static List<String> names(Extraction extraction, TypeSym symbol) {
        List<String> names = List.copyOf(extraction.scan().vocabulary().resolve(symbol).names());
        return names.isEmpty() ? List.of(symbol.candidates().getFirst().name()) : names;
    }
}
