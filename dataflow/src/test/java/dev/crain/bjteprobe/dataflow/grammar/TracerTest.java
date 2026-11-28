package dev.crain.bjteprobe.dataflow.grammar;

import static dev.crain.bjteprobe.dataflow.grammar.TracerTest.Dsl.CONFIGURER;
import static dev.crain.bjteprobe.dataflow.grammar.TracerTest.Dsl.HTTP;
import static dev.crain.bjteprobe.dataflow.grammar.TracerTest.Dsl.NEGATED;
import static dev.crain.bjteprobe.dataflow.grammar.TracerTest.Dsl.RULE;
import static dev.crain.bjteprobe.dataflow.grammar.TracerTest.Dsl.URLS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Resolved;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Vocabulary;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.dataflow.Summaries;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Trace.Outcome;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The tracer's policies for calls a grammar doesn't recognise, on a small builder DSL shaped like HttpSecurity's,
 * compiled when the test runs: the DSL as a library, and the code that configures it as the application.
 */
class TracerTest {
    /** The DSL's states, as {@code SecurityState} has them. */
    enum Dsl { HTTP, URLS, RULE, NEGATED, CONFIGURER }

    /** A recognised call, by method name. */
    record Did(String call) implements Effect {
        @Override
        public String render() {
            return call;
        }
    }

    private static final Map<String, String> LIBRARY = Map.of(
            "dsl/AbstractBuilder.java", """
                    package dsl;
                    public abstract class AbstractBuilder<O, B extends AbstractBuilder<O, B>> {
                        @SuppressWarnings("unchecked")
                        public B tweak() { return (B) this; }
                        public final O build() { return null; }
                        public <C> C shared(Class<C> type) { return null; }
                        @SuppressWarnings("unchecked")
                        public <T extends AbstractBuilder<?, ?>> T find(String name) { return (T) this; }
                    }
                    """,
            "dsl/Http.java", """
                    package dsl;
                    public class Http extends AbstractBuilder<String, Http> {
                        public Configurer basic() { return new Configurer(this); }
                        public Registry authorize() { return new Registry(this); }
                        public Http header(String name) { return this; }
                        public Channel channel() { return new Channel(this); }
                        public Inner inner() { return new Inner(this); }
                        public Http channel(Customizer<Channel> customizer) { return this; }
                        public static void defaults(Http http) { http.basic(); }
                        public static void later(Runnable runnable) { }
                    }
                    """,
            "dsl/Configurer.java", """
                    package dsl;
                    public class Configurer {
                        final Http http;
                        public Configurer(Http http) { this.http = http; }
                        public Http and() { return http; }
                        public Http disable() { return http; }
                        public Options options() { return new Options(this); }
                    }
                    """,
            "dsl/Options.java", """
                    package dsl;
                    public class Options {
                        final Configurer configurer;
                        public Options(Configurer configurer) { this.configurer = configurer; }
                        public Options deny(String what) { return this; }
                        public Configurer same() { return configurer; }
                        @SuppressWarnings("rawtypes")
                        public AbstractBuilder done() { return configurer.http; }
                        @SuppressWarnings("unchecked")
                        public <T extends AbstractBuilder<?, ?>> T back() { return (T) configurer.http; }
                    }
                    """,
            "dsl/Channel.java", """
                    package dsl;
                    public class Channel extends Configurer {
                        public Channel(Http http) { super(http); }
                        public Channel secure(String path) { return this; }
                    }
                    """,
            "dsl/Registry.java", """
                    package dsl;
                    public class Registry {
                        final Http http;
                        public Registry(Http http) { this.http = http; }
                        public Rule match(String pattern) { return new Rule(this); }
                        public Rule any() { return new Rule(this); }
                        public Http and() { return http; }
                    }
                    """,
            "dsl/Rule.java", """
                    package dsl;
                    public class Rule {
                        final Registry registry;
                        public Rule(Registry registry) { this.registry = registry; }
                        public Registry allow() { return registry; }
                        public Registry role(String role) { return registry; }
                        public Rule not() { return this; }
                        public Rule path(String path) { return this; }
                    }
                    """,
            "dsl/Inner.java", """
                    package dsl;
                    public class Inner extends AbstractBuilder<String, Inner> {
                        final Http http;
                        public Inner(Http http) { this.http = http; }
                        public Section<Http> section() { return new Section<>(http); }
                        public Inner section(Customizer<Section<Http>> customizer) { return this; }
                    }
                    """,
            "dsl/Section.java", """
                    package dsl;
                    public class Section<B extends AbstractBuilder<?, B>> {
                        final B builder;
                        public Section(B builder) { this.builder = builder; }
                        public Section<B> tune(String what) { return this; }
                        public B and() { return builder; }
                    }
                    """,
            "dsl/Customizer.java", """
                    package dsl;
                    public interface Customizer<T> {
                        void customize(T t);
                    }
                    """);

    private static final Map<String, String> APPLICATION = Map.of("app/Config.java", """
            package app;
            import dsl.*;
            public class Config {
                public void channel(Http http) { http.channel().secure("/a").and().basic().disable(); }
                public void self(Http http) { http.header("X").tweak().basic(); }
                public Object built(Http http) { return http.header("X").build(); }
                public void rules(Http http) { http.authorize().match("/a").path("/x").allow().match("/b").not().role("X").and().basic(); }
                public void statements(Http http) { Registry rules = http.authorize(); rules.match("/a").allow(); rules.any().role("X"); }
                public void parent(Http http) { http.basic().options().deny("x").same().and().authorize(); }
                public void done(Http http) { ((Http) http.basic().options().done()).authorize(); }
                public void section(Http http) { http.inner().section().tune("x").and().basic(); }
                public void lambda(Http http) { http.inner().section(s -> s.tune("x").and()); }
                public void shared(Http http) { http.shared(Http.class).basic(); http.shared(Configurer.class).disable(); }
                public void found(Http http) { http.<Http>find("x").basic(); }
                public void back(Http http) { http.basic().options().<Http>back().authorize(); }
            }
            """, "app/Helpers.java", """
            package app;
            import dsl.*;
            public class Helpers {
                public Object first(Http http) { return configure(http).basic().disable(); }
                private static Http configure(Http http) { return http.authorize().match("/a").allow().and(); }
                public void ping(Http http, boolean again) { http.header("ping"); if (again) { pong(http, false); } }
                public void pong(Http http, boolean again) { http.header("pong"); if (again) { ping(http, false); } }
                public Object passing(Http http) { return pass(http).basic().disable(); }
                private static Http pass(Http http) { return configure(http); }
            }
            """, "app/Handoff.java", """
            package app;
            import dsl.*;
            public class Handoff {
                public interface Plugin { void apply(Http http); }
                public void library(Http http) { Http.defaults(http); http.basic(); }
                public void plugin(Http http, Plugin plugin) { http.header("x"); plugin.apply(http); }
                public void held(Http http) { http.header("x"); Runnable later = () -> http.basic(); later.run(); }
                public void kept(Http http) { http.channel(c -> c.secure("/a").and().basic()); }
                public void captured(Http http) { http.inner().section(s -> http.basic()); }
                public void boundReference(Http http) { http.channel(new Rules(http)::configure); }
                public void heldFirst(Http http) { Runnable later = () -> http.basic(); Http.later(later); http.header("x"); }
                public void recognisedHolds(Http http) { http.inner().section(new SectionRules(http)); }
                public static class Rules {
                    final Http http;
                    public Rules(Http http) { this.http = http; }
                    public void configure(Channel channel) { http.basic(); }
                }
                public static class SectionRules implements Customizer<Section<Http>> {
                    final Http http;
                    public SectionRules(Http http) { this.http = http; }
                    public void customize(Section<Http> section) { http.basic(); }
                }
            }
            """, "app/Held.java", """
            package app;
            import dsl.*;
            import java.util.*;
            public class Held {
                public interface Plugin { void apply(Object held); }
                public static class Holder { Http http; public void set(Http http) { this.http = http; } }
                public void list(Http http, Plugin plugin) { List<Http> l = new ArrayList<>(); l.add(http); plugin.apply(l); http.basic(); }
                public void map(Http http, Plugin plugin) { Map<String, Http> m = new HashMap<>(); m.put("x", http); plugin.apply(m); http.basic(); }
                public void setter(Http http, Plugin plugin) { http.header("x"); Holder h = new Holder(); h.set(http); plugin.apply(h); }
                public void field(Http http, Plugin plugin) { http.header("x"); Holder h = new Holder(); h.http = http; plugin.apply(h); }
                public void filled(Http http, Plugin plugin) { List<Object> l = new ArrayList<>(); fill(l, http); plugin.apply(l); http.basic(); }
                public void captured(Http http, Plugin plugin) { List<Http> l = new ArrayList<>(); l.add(http); http.channel(c -> plugin.apply(l)); }
                public void nested(Http http, Plugin plugin) {
                    http.header("x"); Holder h = new Holder(); h.set(http); List<Holder> l = new ArrayList<>(); l.add(h); plugin.apply(new Object[]{l});
                }
                public void cycle(Http http, Plugin plugin) { http.header("x"); List<Object> l = new ArrayList<>(); l.add(l); plugin.apply(l); }
                public void unrelated(Http http, Plugin plugin) { http.header("x"); List<String> l = new ArrayList<>(); l.add("x"); plugin.apply(l); }
                private static void fill(List<Object> l, Object value) { l.add(value); }
                public void many(Http http, Plugin plugin) {
                    List<Object> l = new ArrayList<>(); l.add(http);
                    l.add("a"); l.add("b"); l.add("c"); l.add("d"); l.add("e"); l.add("f"); l.add("g"); l.add("h");
                    plugin.apply(l); http.basic();
                }
                public void widened(Http http, Plugin plugin) {
                    List<Object> l = new ArrayList<>(); l.add(http);
                    String name = ""; for (int i = 0; i < 3; i++) { name = name + i; l.add(name); }
                    plugin.apply(l); http.basic();
                }
            }
            """, "app/Paths.java", """
            package app;
            import dsl.*;
            public class Paths {
                public void a(Http http) { rules(http, "/a"); }
                public void b(Http http) { rules(http, "/b"); }
                public void given(Http http, String path) { rules(http, path); }
                public void computed(Http http) { rules(http, System.getProperty("path")); }
                private static void rules(Http http, String path) { http.authorize().match(path).allow(); }
            }
            """);

    private static final Component DSL = new Component("dsl");
    private static final Symbol.TypeSym HTTP_TYPE = type("Http");
    private static final Symbol.TypeSym CONFIGURER_TYPE = type("Configurer");
    private static final Symbol.TypeSym REGISTRY_TYPE = type("Registry");
    private static final Symbol.TypeSym RULE_TYPE = type("Rule");
    private static final Symbol.TypeSym INNER_TYPE = type("Inner");

    /** What HttpSecurityGrammar does with calls it doesn't recognise. */
    private static final Function<Dsl, Unrecognised<Dsl>> POLICIES = state -> switch (state) {
        case HTTP, CONFIGURER -> Unrecognised.keepSelf(Unrecognised.nestedOpaque(HTTP, CONFIGURER));
        case URLS, RULE -> Unrecognised.opaque(URLS, RULE);
        case NEGATED -> Unrecognised.opaque(URLS, NEGATED);
    };

    private static final Grammar<Dsl, Did> GRAMMAR = grammar();

    /** Every symbol is there, spelled as its candidates say. */
    private static final Vocabulary VOCABULARY = symbol -> new Resolved(symbol,
            symbol.candidates().stream().map(Candidate::name).collect(Collectors.toCollection(TreeSet::new)), Resolved.How.PRESENT, List.of());

    @TempDir
    static Path dir;

    private static Input input;
    private static CodeIndex index;

    @BeforeAll
    static void compile() throws IOException {
        Path library = javac("lib", LIBRARY, List.of());
        Path application = javac("app", APPLICATION, List.of(library));
        input = Inputs.builder().application(application).library(library).librariesComplete(true).build();
        index = ClassFileCodeIndex.of(input);
    }

    @AfterAll
    static void close() {
        input.close();
    }

    private static Symbol.TypeSym type(String name) {
        return new Symbol.TypeSym(name, List.of(new Candidate("dsl." + name, DSL, VersionRange.ALL)));
    }

    private static Symbol.MethodSym method(Symbol.TypeSym owner, String... names) {
        return new Symbol.MethodSym(owner.id() + "." + String.join("|", names), owner,
                Arrays.stream(names).map(name -> new Candidate(name, DSL, VersionRange.ALL)).toList());
    }

    private static Grammar<Dsl, Did> grammar() {
        return grammar(call -> new Did(call.name()));
    }

    /** The grammar, with {@code match(..)}'s effect made by {@code match}. */
    private static Grammar<Dsl, Did> grammar(Function<Call, Did> match) {
        Grammar.Builder<Dsl, Did> g = Grammar.builder("dsl", Dsl.class, Did.class);
        g.root(HTTP_TYPE, HTTP);
        g.from(HTTP).on(method(HTTP_TYPE, "basic")).opens(CONFIGURER).effect(call -> new Did(call.name()));
        g.from(HTTP).on(method(HTTP_TYPE, "authorize")).opens(URLS).effect(call -> new Did(call.name()));
        g.from(CONFIGURER).on(method(CONFIGURER_TYPE, "and")).closes();
        g.from(CONFIGURER).on(method(CONFIGURER_TYPE, "disable")).closes().effect(call -> new Did(call.name()));
        g.from(URLS).on(method(REGISTRY_TYPE, "match", "any")).stays(RULE).effect(match::apply);
        g.from(URLS).on(method(REGISTRY_TYPE, "and")).closes();
        g.from(RULE).on(method(RULE_TYPE, "allow", "role")).stays(URLS).effect(call -> new Did(call.name()));
        g.from(RULE).on(method(RULE_TYPE, "not")).stays(NEGATED);
        g.from(NEGATED).on(method(RULE_TYPE, "allow", "role")).stays(URLS).effect(call -> new Did("not " + call.name()));
        g.from(HTTP).on(method(HTTP_TYPE, "inner")).opens(CONFIGURER).effect(call -> new Did(call.name()));
        g.from(CONFIGURER).on(method(INNER_TYPE, "section(dsl.Customizer)")).stays(CONFIGURER).customizes(0).effect(call -> new Did(call.name()));
        return g.unrecognised(POLICIES).build();
    }

    private static Path javac(String name, Map<String, String> sources, List<Path> classpath) throws IOException {
        Path out = Files.createDirectories(dir.resolve(name));
        Path src = Files.createDirectories(dir.resolve(name + "-src"));
        List<String> args = new ArrayList<>(List.of("-d", out.toString(), "-g", "-parameters", "-proc:none"));
        if (!classpath.isEmpty()) {
            args.addAll(List.of("-classpath", classpath.stream().map(Path::toString).collect(Collectors.joining(java.io.File.pathSeparator))));
        }
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = src.resolve(source.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue());
            args.add(file.toString());
        }
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
        assertThat(status).as(errors.toString(StandardCharsets.UTF_8)).isZero();
        return out;
    }

    private static Trace<Dsl, Did> trace(Grammar<Dsl, Did> grammar, String method) {
        var config = index.type(TypeName.of("app.Config")).orElseThrow();
        return new Tracer<>(grammar, VOCABULARY, index, Summaries.of(index)).trace(config.methods(method).getFirst().ref());
    }

    private static Trace<Dsl, Did> trace(String method) {
        return trace(GRAMMAR, method);
    }

    private static Trace.Step<Dsl, Did> step(Trace<Dsl, Did> trace, String method) {
        return trace.steps().stream().filter(step -> step.method().equals(method)).findFirst().orElseThrow();
    }

    private static List<String> lines(Trace<Dsl, Did> trace) {
        return trace.steps().stream().map(Trace.Step::render).toList();
    }

    /**
     * A builder method the grammar doesn't know that returns another object ({@code requiresChannel()}): its result is
     * opaque, in a scope nested in the builder's, so the configurer's {@code and()} that resolves it returns to the
     * builder, and the chain goes on.
     */
    @Test
    void anUnknownConfigurerIsOpaqueAndItsAndReturnsToTheBuilder() {
        Trace<Dsl, Did> trace = trace("channel");
        assertThat(lines(trace)).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.channel() (opaque)",
                "HTTP|CONFIGURER.secure(\"/a\") (opaque)",
                "CONFIGURER.and() (resolved past channel, secure)",
                "HTTP.basic() => basic",
                "CONFIGURER.disable() => disable");
        assertThat(step(trace, "and").skipped()).containsExactly(step(trace, "channel"), step(trace, "secure"));
        assertThat(step(trace, "basic").root()).isZero();
        // secure() returns its own type, not that of a value the opaque one is nested in, so it doesn't return anywhere:
        // the value stays opaque and nested, and the and() that resolves it closes the nested scope.

        // In the builder's scope instead, the and() returns past the builder: its result isn't traced, and the builder
        // after it starts a chain of its own.
        Trace<Dsl, Did> sibling = trace(GRAMMAR.withUnrecognised(state -> switch (state) {
            case HTTP, CONFIGURER -> Unrecognised.keepSelf(Unrecognised.opaque(HTTP, CONFIGURER));
            default -> POLICIES.apply(state);
        }), "channel");
        assertThat(sibling.steps()).filteredOn(step -> step.outcome() == Outcome.ROOT).hasSize(2);
        assertThat(step(sibling, "basic").root()).isEqualTo(step(sibling, "and").index() + 1);
    }

    /**
     * A call on an opaque value that is declared to return the type of a value it is nested in returns to that value
     * ({@code frameOptions().sameOrigin()} returns {@code headers()}' configurer): the opaque scope closes, and the
     * configurer's {@code and()} after it returns to the builder. The step lists the calls before it since the value
     * went opaque. A raw type ({@code done()}'s {@code AbstractBuilder}) returns to the innermost enclosing value of a
     * subtype, here the builder, closing both scopes.
     */
    @Test
    void aCallReturningAnEnclosingValuesTypeReturnsToIt() {
        Trace<Dsl, Did> parent = trace("parent");
        assertThat(lines(parent)).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.basic() => basic",
                "CONFIGURER.options() (opaque)",
                "HTTP|CONFIGURER.deny(\"x\") (opaque)",
                "HTTP|CONFIGURER.same() (returned past options, deny)",
                "CONFIGURER.and()",
                "HTTP.authorize() => authorize");
        assertThat(step(parent, "same").outcome()).isEqualTo(Outcome.RETURNED);
        assertThat(step(parent, "same").skipped()).containsExactly(step(parent, "options"), step(parent, "deny"));
        assertThat(parent.resolvedPast()).containsExactly(step(parent, "same"));
        assertThat(step(parent, "and").receiver()).isEqualTo(step(parent, "same").index());

        assertThat(lines(trace("done"))).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.basic() => basic",
                "CONFIGURER.options() (opaque)",
                "HTTP|CONFIGURER.done() (returned past options)",
                "HTTP.authorize() => authorize");
    }

    /**
     * A builder method the grammar doesn't know that returns the builder keeps the state: {@code tweak()}'s {@code B},
     * bound from the builder's generic superclass, is Http. {@code O build()} returns what Http binds {@code O} to,
     * String, which is not the builder's type.
     */
    @Test
    void anUnknownCallReturningItsReceiversTypeKeepsTheState() {
        Trace<Dsl, Did> trace = trace("self");
        assertThat(lines(trace)).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.header(\"X\") (kept)",
                "HTTP.tweak() (kept)",
                "HTTP.basic() => basic");
        assertThat(step(trace, "tweak").args()).isEmpty();
        assertThat(lines(trace("built"))).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.header(\"X\") (kept)",
                "HTTP.build() (opaque)");
    }

    /**
     * A registry's opaque values stay in the registry's scope: a rule and its registry are one level, so the registry's
     * {@code and()} after a rule resolved past an unknown modifier still returns to the builder. Nested, it would
     * return to the rule.
     */
    @Test
    void aRegistrysOpaqueValueStaysAtItsLevel() {
        Trace<Dsl, Did> trace = trace("rules");
        assertThat(lines(trace)).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.authorize() => authorize",
                "URLS.match(\"/a\") => match",
                "RULE.path(\"/x\") (opaque)",
                "RULE.allow() => allow (resolved past path)",
                "URLS.match(\"/b\") => match",
                "RULE.not()",
                "NEGATED.role(\"X\") => not role",
                "URLS.and()",
                "HTTP.basic() => basic");

        Trace<Dsl, Did> nested = trace(GRAMMAR.withUnrecognised(state -> switch (state) {
            case URLS, RULE -> Unrecognised.nestedOpaque(URLS, RULE);
            default -> POLICIES.apply(state);
        }), "rules");
        assertThat(step(nested, "basic").render()).isEqualTo("RULE.basic() (opaque)");
    }

    /**
     * A generic {@code and()} returns to the value of exactly its bound type. {@code Section<B>.and()} returns {@code B},
     * which erases to AbstractBuilder: the inner builder and Http both are one, and the inner builder is the innermost.
     * Bound from the opaque value's type, {@code Section<Http>}, it is Http, so the chain goes on at the builder; nothing
     * was erased.
     */
    @Test
    void aGenericAndReturnsToTheValueOfItsBoundType() {
        Trace<Dsl, Did> trace = trace("section");
        assertThat(lines(trace)).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.inner() => inner",
                "CONFIGURER.section() (opaque)",
                "HTTP|CONFIGURER.tune(\"x\") (opaque)",
                "HTTP|CONFIGURER.and() (returned past section, tune)",
                "HTTP.basic() => basic");
        assertThat(trace.steps()).allSatisfy(step -> assertThat(step.erased()).isEmpty());
        assertThat(trace.steps().get(step(trace, "basic").receiver()).method()).isEqualTo("and");
    }

    /**
     * A customizer lambda's parameter has the type the customizing method gives its {@code Customizer<T>}: here
     * {@code Section<Http>}, where the lambda's own method has the raw {@code Section}. So its {@code and()} returns Http,
     * not an erased {@code B}: not the section, so the value goes opaque, and the step has no erasure to report.
     */
    @Test
    void aLambdasParameterIsBoundFromWhatItIsPassedAs() {
        assertThat(lines(trace("lambda"))).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.inner() => inner",
                "CONFIGURER.section(fn Config#lambda$lambda$0) => section",
                "  CONFIGURER.tune(\"x\") (kept)",
                "  CONFIGURER.and() (opaque)");
    }

    /**
     * A method's type variable is bound by a class literal argument: {@code shared(Http.class)} returns the builder's own
     * type, so it keeps the state, and {@code shared(Configurer.class)} returns a configurer, opaque until a call decides
     * it. Erased, both would be {@code Object}: opaque.
     */
    @Test
    void aClassLiteralBindsTheResultsType() {
        assertThat(lines(trace("shared"))).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.shared(Http.class) (kept)",
                "HTTP.basic() => basic",
                "HTTP.shared(Configurer.class) (opaque)",
                "CONFIGURER.disable() => disable (resolved past shared)");
    }

    /**
     * Where nothing binds a type variable, its erasure is read, and the step says so: {@code find(..)}'s {@code T} erases
     * to AbstractBuilder, a supertype of the builder, so it keeps the state; {@code back()}'s returns to the builder, the
     * innermost enclosing value of a subtype.
     */
    @Test
    void anErasedTypeIsRecordedOnTheStepItDecided() {
        Trace<Dsl, Did> found = trace("found");
        assertThat(lines(found)).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.find(\"x\") (kept; T erased to AbstractBuilder)",
                "HTTP.basic() => basic");
        assertThat(step(found, "find").erased()).containsExactly("T erased to AbstractBuilder");
        assertThat(lines(trace("back"))).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.basic() => basic",
                "CONFIGURER.options() (opaque)",
                "HTTP|CONFIGURER.back() (returned past options; T erased to AbstractBuilder)",
                "HTTP.authorize() => authorize");
    }

    /** Each step as {@code method <- the method of its receiver step}, {@code ROOT} for the value entering the grammar. */
    private static List<String> receivers(Trace<Dsl, Did> trace) {
        return trace.steps().stream().filter(step -> step.outcome() != Outcome.ROOT).map(step -> {
            Trace.Step<Dsl, Did> receiver = trace.steps().get(step.receiver());
            return step.method() + " <- " + (receiver.outcome() == Outcome.ROOT ? "ROOT" : receiver.method());
        }).toList();
    }

    /**
     * Each step records the step whose result it was called on: a rule's receiver is its matcher, one hop through
     * not() or an unknown modifier. It follows the value, so a second chain on the same registry points back at the
     * call that made the registry, not at the call before it.
     */
    @Test
    void aStepsReceiverIsTheStepThatMadeItsValue() {
        Trace<Dsl, Did> rules = trace("rules");
        assertThat(rules.steps()).extracting(Trace.Step::receiver).containsExactly(-1, 0, 1, 2, 3, 4, 5, 6, 7, 8);
        assertThat(receivers(rules)).containsExactly("authorize <- ROOT", "match <- authorize", "path <- match", "allow <- path",
                "match <- allow", "not <- match", "role <- not", "and <- role", "basic <- and");
        Trace.Step<Dsl, Did> role = step(rules, "role");
        Trace.Step<Dsl, Did> not = rules.steps().get(role.receiver());
        assertThat(not.method()).isEqualTo("not");
        assertThat(rules.steps().get(not.receiver()).renderArgs()).isEqualTo("\"/b\"");

        assertThat(receivers(trace("statements"))).containsExactly("authorize <- ROOT", "match <- authorize", "allow <- match",
                "any <- authorize", "role <- any");
        assertThat(receivers(trace("channel"))).containsExactly("channel <- ROOT", "secure <- channel", "and <- secure", "basic <- and",
                "disable <- basic");
    }

    /**
     * A helper the builder is passed to before anything is called on it ({@code configure(http).basic()}) is part of
     * the caller's chain: the builder enters the grammar at the call, the helper's steps follow one level deeper, and
     * what it returns goes on in the chain. Of every method's trace, a helper's that an outer trace was followed into is
     * left out ({@link Trace#outermost}), one that only passes the builder on to another ({@code pass}) included;
     * methods that only call each other have no outer trace, so each keeps its own.
     */
    @Test
    void aHelperIsPartOfItsCallersChain() {
        TypeInfo helpers = index.type(TypeName.of("app.Helpers")).orElseThrow();
        Tracer<Dsl, Did> tracer = new Tracer<>(GRAMMAR, VOCABULARY, index, Summaries.of(index));
        Trace<Dsl, Did> first = tracer.trace(helpers.methods("first").getFirst().ref());
        assertThat(lines(first)).containsExactly(
                "HTTP <- p0(http)",
                "  HTTP.authorize() => authorize",
                "  URLS.match(\"/a\") => match",
                "  RULE.allow() => allow",
                "  URLS.and()",
                "HTTP.basic() => basic",
                "CONFIGURER.disable() => disable");
        assertThat(first.steps()).extracting(Trace.Step::root).containsOnly(0);
        assertThat(step(first, "basic").receiver()).as("basic() is called on what configure returned").isEqualTo(step(first, "and").index());

        // pass has no step of its own: it only gives the builder to configure, whose steps are two levels down.
        Trace<Dsl, Did> passing = tracer.trace(helpers.methods("passing").getFirst().ref());
        assertThat(lines(passing)).containsExactly(
                "HTTP <- p0(http)",
                "    HTTP.authorize() => authorize",
                "    URLS.match(\"/a\") => match",
                "    RULE.allow() => allow",
                "    URLS.and()",
                "HTTP.basic() => basic",
                "CONFIGURER.disable() => disable");
        assertThat(passing.entered()).extracting(MethodRef::name).containsExactly("pass", "configure");

        List<Trace<Dsl, Did>> all = helpers.methods().stream().map(method -> tracer.trace(method.ref())).filter(trace -> !trace.isEmpty()).toList();
        assertThat(all).extracting(trace -> trace.method().name()).containsExactly("first", "configure", "ping", "pong", "passing", "pass");
        assertThat(Trace.outermost(all)).extracting(trace -> trace.method().name()).containsExactly("first", "ping", "pong", "passing");
    }

    /**
     * A helper's parameter holding text is what the caller passed at that call: {@code a} and {@code b} call one helper
     * with different literals, and each chain has its own. A parameter of the method the trace starts at, or a value
     * the caller computes, isn't fixed: the effect keeps the parameter, the step says why, and the chain is partial.
     */
    @Test
    void aHelpersParameterIsWhatItsCallerPassed() {
        Grammar<Dsl, Did> reading = grammar(call -> new Did(call.name() + " " + call.args().stream().map(Val::render).toList()));
        TypeInfo paths = index.type(TypeName.of("app.Paths")).orElseThrow();
        Tracer<Dsl, Did> tracer = new Tracer<>(reading, VOCABULARY, index, Summaries.of(index));
        java.util.function.Function<String, Trace<Dsl, Did>> of = name -> tracer.trace(paths.methods(name).getFirst().ref());
        assertThat(step(of.apply("a"), "match").render()).isEqualTo("  URLS.match(p1(path)) => match [\"/a\"]");
        assertThat(step(of.apply("b"), "match").render()).isEqualTo("  URLS.match(p1(path)) => match [\"/b\"]");
        assertThat(of.apply("a").partialChains()).isEmpty();

        Trace<Dsl, Did> given = of.apply("given");
        assertThat(step(given, "match").render()).isEqualTo("  URLS.match(p1(path)) => match [p1(path)] "
                + "(p1(path) not fixed: it is Paths#given's parameter p1(path), which its caller passes)");
        assertThat(given.partialChains()).containsOnlyKeys(0);
        assertThat(step(of.apply("computed"), "match").unfixed())
                .containsExactly("p1(path) not fixed: Paths#computed passes System#getProperty(\"path\"), which isn't made of constants");
        // An effect that doesn't read the argument says nothing about it.
        assertThat(new Tracer<>(GRAMMAR, VOCABULARY, index, Summaries.of(index)).trace(paths.methods("given").getFirst().ref()).partialChains())
                .isEmpty();
    }

    /**
     * Whether a step reports a part the code doesn't fix is the grammar's to say, by what it shows of the effect
     * ({@link Grammar#readings}, {@link Grammar#reads}). Here the effect holds the argument; a grammar that shows only
     * the call's name doesn't read it, so the step says nothing and the chain is complete. One that reads it, though
     * what it shows wouldn't change, reports it; so does the plain grammar, which shows the effect itself.
     */
    @Test
    void anUnfixedPartIsReportedOnlyWhereTheGrammarReadsIt() {
        Grammar<Dsl, Did> reading = grammar(call -> new Did(call.name() + " " + call.args().stream().map(Val::render).toList()));
        Grammar<Dsl, Did> namesOnly = new Grammar<>(reading) {
            @Override
            public Object readings(Did effect) {
                return effect.call().split(" ")[0];
            }
        };
        Grammar<Dsl, Did> readsIt = new Grammar<>(namesOnly) {
            @Override
            public Object readings(Did effect) {
                return effect.call().split(" ")[0];
            }

            @Override
            public boolean reads(Did effect, Val part) {
                return effect.call().contains(part.render());
            }
        };
        MethodRef given = index.type(TypeName.of("app.Paths")).orElseThrow().methods("given").getFirst().ref();
        Trace<Dsl, Did> quiet = new Tracer<>(namesOnly, VOCABULARY, index, Summaries.of(index)).trace(given);
        assertThat(step(quiet, "match").render()).isEqualTo("  URLS.match(p1(path)) => match [p1(path)]");
        assertThat(quiet.partialChains()).isEmpty();
        for (Grammar<Dsl, Did> reports : List.of(readsIt, reading)) {
            Trace<Dsl, Did> trace = new Tracer<>(reports, VOCABULARY, index, Summaries.of(index)).trace(given);
            assertThat(step(trace, "match").unfixed()).containsExactly("p1(path) not fixed: it is Paths#given's parameter p1(path), which its caller passes");
            assertThat(trace.partialChains()).containsOnlyKeys(0);
        }
    }

    private static Trace<Dsl, Did> handoff(Grammar<Dsl, Did> grammar, String method) {
        var handoff = index.type(TypeName.of("app.Handoff")).orElseThrow();
        return new Tracer<>(grammar, VOCABULARY, index, Summaries.of(index)).trace(handoff.methods(method).getFirst().ref());
    }

    /**
     * A traced value given to code the tracer doesn't follow is HANDED, and its chain partial: a library method (a value
     * of a root type nothing was called on yet enters the grammar first, so what is called on it after is the same
     * chain), an interface method, and a lambda that captured it, called through its interface.
     */
    @Test
    void aValueGivenToCodeTheTracerDoesntFollowIsHanded() {
        Trace<Dsl, Did> library = handoff(GRAMMAR, "library");
        assertThat(lines(library)).containsExactly("HTTP <- p0(http)", "HTTP.defaults(p0(http)) (handed)", "HTTP.basic() => basic");
        assertThat(library.partialChains()).containsOnlyKeys(0);
        assertThat(step(library, "defaults").called().orElseThrow().owner().binaryName()).isEqualTo("dsl.Http");

        Trace<Dsl, Did> plugin = handoff(GRAMMAR, "plugin");
        assertThat(lines(plugin)).containsExactly("HTTP <- p0(http)", "HTTP.header(\"x\") (kept)", "HTTP.apply(p0(http)) (handed)");
        assertThat(plugin.partialChains()).containsOnlyKeys(0);

        Trace<Dsl, Did> held = handoff(GRAMMAR, "held");
        assertThat(lines(held)).contains("HTTP.run() (handed)");
        assertThat(held.dropped()).extracting(Trace.Step::outcome).containsExactly(Outcome.HANDED);
    }

    /**
     * A grammar that searches functions follows one given to a call it doesn't recognise: its parameter is what the call
     * would have returned with no function, opaque and nested in the receiver's scope, and only searched (no candidate
     * reads its calls), so {@code c.secure(..).and()} returns to the builder and {@code basic()} is read there. Without
     * the flag, the function isn't followed.
     */
    @Test
    void aKeptCallsFunctionIsSearched() {
        Grammar<Dsl, Did> searching = searching();
        Trace<Dsl, Did> kept = handoff(searching, "kept");
        assertThat(lines(kept)).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.channel(fn Handoff#lambda$kept$0) (kept)",
                "  HTTP|CONFIGURER.secure(\"/a\") (opaque)",
                "  HTTP|CONFIGURER.and() (returned past channel, secure)",
                "  HTTP.basic() => basic");
        assertThat(step(kept, "channel").followed()).containsExactly(0);
        assertThat(kept.partialChains()).containsOnlyKeys(0);
        assertThat(lines(handoff(GRAMMAR, "kept"))).containsExactly("HTTP <- p0(http)", "HTTP.channel(fn Handoff#lambda$kept$0) (kept)");
    }

    /**
     * What a followed function captured that is traced is that value inside it: {@code http.basic()} in a customizer is
     * the chain's step; {@code http} there doesn't start a chain of its own.
     */
    @Test
    void aFollowedFunctionsCapturedValueIsTheChains() {
        Trace<Dsl, Did> captured = handoff(GRAMMAR, "captured");
        assertThat(lines(captured)).containsExactly(
                "HTTP <- p0(http)",
                "HTTP.inner() => inner",
                "CONFIGURER.section(fn Handoff#lambda$captured$0(p0(http))) => section",
                "  HTTP.basic() => basic");
        assertThat(captured.steps()).extracting(Trace.Step::root).containsOnly(0);
    }

    /**
     * A bound method reference whose receiver holds the chain, given to a searched call; a lambda holding a value nothing
     * was called on yet, given to a library method; an object holding the chain given as a recognised call's customizer.
     * Each hands the chain.
     */
    @Test
    void whatHoldsTheChainIsHandedWhereverItGoes() {
        Trace<Dsl, Did> bound = handoff(searching(), "boundReference");
        assertThat(bound.dropped()).extracting(Trace.Step::outcome).contains(Outcome.HANDED);
        assertThat(bound.partialChains()).containsKey(0);
        Trace<Dsl, Did> first = handoff(GRAMMAR, "heldFirst");
        assertThat(lines(first)).startsWith("HTTP <- p0(http)", "HTTP.later(fn Handoff#lambda$heldFirst$0(p0(http))) (handed)");
        assertThat(first.partialChains()).containsOnlyKeys(0);
        Trace<Dsl, Did> recognised = handoff(GRAMMAR, "recognisedHolds");
        assertThat(recognised.dropped()).extracting(Trace.Step::outcome).contains(Outcome.HANDED);
        assertThat(recognised.partialChains()).containsOnlyKeys(0);
    }

    private static Trace<Dsl, Did> held(Grammar<Dsl, Did> grammar, String method) {
        var held = index.type(TypeName.of("app.Held")).orElseThrow();
        return new Tracer<>(grammar, VOCABULARY, index, Summaries.of(index)).trace(held.methods(method).getFirst().ref());
    }

    /**
     * A mutable object filled with the chain after it was made hands it, wherever it goes: what an object holds is not
     * only what it was made with, so none of these chains is complete. A list's {@code add} (the chain enters where the
     * list is given it, as the heap is the method's, not the moment's), a map's {@code put}, a setter (followed, and doing
     * nothing to the chain; it is given the holder, so it is handed the chain too), a field write, a callee that fills
     * the list (its summary's write), a list captured by a searched lambda, and a holder inside a list inside an array. A
     * list that holds only text, and a list that holds itself, hand nothing.
     */
    @Test
    void aMutableObjectThatHoldsTheChainHandsIt() {
        Trace<Dsl, Did> list = held(GRAMMAR, "list");
        assertThat(lines(list)).containsExactly("HTTP <- p0(http)", "HTTP.add(p0(http)) (handed)", "HTTP.apply(new ArrayList()) (handed)",
                "HTTP.basic() => basic");
        assertThat(list.partialChains()).containsOnlyKeys(0);
        assertThat(lines(held(GRAMMAR, "map"))).contains("HTTP.apply(new HashMap()) (handed)");
        Trace<Dsl, Did> setter = held(GRAMMAR, "setter");
        // The setter is followed, and its receiver holds the chain (the heap is the method's), so it is handed the chain too.
        // Inside it, the write into this (an object the setter didn't allocate) hands it as well.
        assertThat(lines(setter)).containsExactly("HTTP <- p0(http)", "HTTP.header(\"x\") (kept)", "HTTP.set(p0(http)) (handed)",
                "  HTTP: this.http = p0(http) (handed)", "HTTP.apply(new Holder()) (handed)");
        assertThat(setter.partialChains()).containsOnlyKeys(0);
        assertThat(lines(held(GRAMMAR, "field"))).containsExactly("HTTP <- p0(http)", "HTTP.header(\"x\") (kept)",
                "HTTP.apply(new Holder()) (handed)");
        assertThat(lines(held(GRAMMAR, "filled"))).contains("HTTP.apply(new ArrayList()) (handed)");
        assertThat(held(GRAMMAR, "filled").partialChains()).containsOnlyKeys(0);
        Trace<Dsl, Did> captured = held(searching(), "captured");
        assertThat(captured.dropped()).extracting(Trace.Step::outcome).contains(Outcome.HANDED);
        assertThat(captured.partialChains()).containsOnlyKeys(0);
        assertThat(lines(held(GRAMMAR, "nested"))).contains("HTTP.apply(Object[]{0: new ArrayList()}) (handed)");

        // A slot the dataflow merged past its bounds (more than 8 values, or widened in a loop) keeps its
        // sources, and still holds the chain.
        assertThat(lines(held(GRAMMAR, "many"))).contains("HTTP.apply(new ArrayList()) (handed)");
        assertThat(held(GRAMMAR, "many").partialChains()).containsOnlyKeys(0);
        assertThat(lines(held(GRAMMAR, "widened"))).contains("HTTP.apply(new ArrayList()) (handed)");
        assertThat(held(GRAMMAR, "widened").partialChains()).containsOnlyKeys(0);

        assertThat(lines(held(GRAMMAR, "unrelated"))).containsExactly("HTTP <- p0(http)", "HTTP.header(\"x\") (kept)");
        assertThat(held(GRAMMAR, "unrelated").partialChains()).isEmpty();
        assertThat(lines(held(GRAMMAR, "cycle"))).containsExactly("HTTP <- p0(http)", "HTTP.header(\"x\") (kept)");
    }

    /** The grammar, searching the functions given to calls it doesn't recognise. */
    private static Grammar<Dsl, Did> searching() {
        Grammar.Builder<Dsl, Did> g = Grammar.builder("dsl", Dsl.class, Did.class);
        g.root(HTTP_TYPE, HTTP);
        g.from(HTTP).on(method(HTTP_TYPE, "basic")).opens(CONFIGURER).effect(call -> new Did(call.name()));
        g.from(CONFIGURER).on(method(CONFIGURER_TYPE, "and")).closes();
        return g.unrecognised(POLICIES).searchesFunctions().build();
    }

    @Test
    void policiesRender() {
        assertThat(GRAMMAR.unrecognised(HTTP).render()).isEqualTo("keep-self else nested opaque(HTTP|CONFIGURER)");
        assertThat(GRAMMAR.unrecognised(URLS).render()).isEqualTo("opaque(URLS|RULE)");
        assertThatThrownBy(() -> Unrecognised.keepSelf(Unrecognised.<Dsl>keepSelf(Unrecognised.drop())))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
