package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.Summaries;
import dev.crain.bjteprobe.dataflow.Summary;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.BeanOrder;
import dev.crain.bjteprobe.spring.beans.Enabled;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which bean Spring runs a {@code WebSecurity} customizer's code through: {@code m.customizerBean}, so a query can ask
 * {@code enabled(b)} of it, as of a chain's bean.
 *
 * <p>Spring customizes the one {@code WebSecurity} only through beans: {@code WebSecurityConfiguration} is given every
 * {@code WebSecurityCustomizer} bean ({@code setWebSecurityCustomizers}) and calls {@code customize(webSecurity)} on
 * each, and applies every {@code WebSecurityConfigurer} bean ({@code AutowiredWebSecurityConfigurersIgnoreParents}'s
 * {@code getBeansOfType(WebSecurityConfigurer.class)}), whose {@code init} and {@code configure} run on it; 5.x's
 * {@code WebSecurityConfigurerAdapter} is one (javap of spring-security-config 5.7.11, 6.5.11 and 7.2.0). So the code
 * {@code m} (a method, or a lambda in it) runs for a customizer bean when:
 * <ul>
 * <li>the bean's {@code @Bean} method returns a function (a lambda or a method reference, made there or in a method it
 * calls: the summary's returned value) whose body is {@code m}, or writes {@code m} as a lambda; or</li>
 * <li>the bean's object is of a class whose {@code customize(WebSecurity)} (a customizer) or {@code init}/
 * {@code configure(WebSecurity)} (a configurer), resolved through its hierarchy, is {@code m} (or writes it): so an
 * overridden base method, and any other method of the class, isn't one.</li>
 * </ul>
 * Rows are those beans, with their rows' truth. Where some customizer bean's object can't be read (a {@code @Bean} method
 * returning a field, or what a call returns that the code doesn't show) and {@code m} matched none, the rows are
 * <b>partial</b>, saying which bean: that bean may be {@code m}'s, so an {@code exists} over them is UNKNOWN, never
 * FALSE. Complete with no row: no bean runs {@code m} as a customizer (code Spring doesn't call so).
 *
 * <p>{@link #runs} reads a customizer's beans under a statement's assumptions, for an {@code Ignore} step's
 * {@code request}. A customizer is sure where a bean that runs it is enabled under the assumptions, which with none is
 * a TRUE row with no condition, or with a condition the config files decide TRUE.
 */
public final class WebCustomizers {
    private static final Object MEMO = new Object();
    private static final Object OBJECTS_MEMO = new Object();
    private static final int MAX_HOPS = 16;

    /** {@code m.customizerBean}: the beans Spring runs {@code m} through as a {@code WebSecurity} customizer. */
    public static final MultiAttr<MethodRef, Bean> CUSTOMIZER_BEAN = CodeTypes.METHOD.many("customizerBean", Bean.TYPE, WebCustomizers::customizers);

    private WebCustomizers() {
    }

    /** What a customizer bean's object is: the function bodies it may be, the classes it may be, or unknown. */
    private record Objects(Set<MethodRef> bodies, Set<TypeName> classes, Optional<String> unknown) {
    }

    /**
     * {@code m}'s customizer beans, and whether some customizer bean's object can't be read (so it may run {@code m}
     * too, beside those found): {@code m.customizerBean}'s rows are partial for that only where none was found.
     */
    private record Read(Rows<Bean> rows, boolean unread) {
    }

    static Rows<Bean> customizers(MethodRef method, FactAccess facts) {
        return customizerRead(method, facts).rows();
    }

    private static Read customizerRead(MethodRef method, FactAccess facts) {
        Map<MethodRef, Read> memo = facts.memo(MEMO, ConcurrentHashMap::new);
        return memo.computeIfAbsent(method, key -> read(key, facts));
    }

    /**
     * Whether Spring runs the customizer code {@code method} under {@code assumptions}, as {@code enabled(b)} reads its
     * beans: TRUE where a bean that runs it surely exists and is enabled (a TRUE row, {@code enabled} TRUE: no
     * condition, or one the assumptions or the config files decide); FALSE where every bean that runs it surely isn't
     * (each row FALSE or {@code enabled} FALSE), the rows complete and no customizer bean's object unread (one that
     * can't be read may be another object of the same class, so may run it too); UNKNOWN otherwise.
     *
     * <p>Code no customizer bean is known to run ({@code m.customizerBean} complete with no row, or partial with none:
     * a {@code static void helper(WebSecurity web)} no bean's customizer calls) is UNKNOWN by default (in the upper
     * reading only), the safest reading; {@code ignoreDeadCode} makes it FALSE, contributing nothing, where no entry
     * point reaches it either ({@link LiveCode}, with the contributors of the domains in scope).
     * {@code m.customizerBean} reads only the code Spring calls and the lambdas written in it, so a customizer's
     * {@code Consumer<WebSecurity> c = Helpers::ignore; c.accept(web)}, or a lambda held in a field, has no row though
     * it runs; {@link LiveCode} reaches it. A customizer bean found for it, conditional or with another bean unread,
     * isn't dead code: that stays as above.
     */
    static Tri runs(MethodRef method, FactAccess facts, List<Assumption> assumptions, LiveCode live) {
        Read read = customizerRead(method, facts);
        Rows<Bean> rows = read.rows();
        if (!live.off() && rows.facts().isEmpty() && !live.reaches(method)) {
            return Tri.FALSE;
        }
        Tri any = Tri.FALSE;
        for (Fact<Bean> row : rows.facts()) {
            any = any.or(row.truth().and(Enabled.of(row.value(), facts, assumptions).value()));
        }
        if (any == Tri.TRUE) {
            return Tri.TRUE;
        }
        return rows.completeness() == Completeness.COMPLETE && !rows.facts().isEmpty() && !read.unread() ? any : Tri.UNKNOWN;
    }

    /**
     * The code an entry point reaches where a statement reads {@code facts} under {@code ignoreDeadCode} (with the
     * contributors of its domains in scope): where a statement runs ({@link FunctionContext}, whose result then says it
     * read the setting); {@link LiveCode#OFF} where the setting is off, and for a strategy, whose rows never rest on
     * it.
     */
    static LiveCode live(FactAccess facts) {
        return facts instanceof FunctionContext ? LiveCode.of(facts) : LiveCode.OFF;
    }

    private static Read read(MethodRef method, FactAccess facts) {
        Optional<CodeIndex> found = facts.scan().facet(CodeIndex.class);
        Location at = Location.member(method.owner().binaryName(), method.name() + method.descriptor());
        if (found.isEmpty()) {
            return new Read(partial(List.of(), "the scan has no code index", at), true);
        }
        CodeIndex index = found.get();
        // m and the methods that write it as a lambda, innermost first.
        List<MethodRef> writers = new ArrayList<>();
        writers.add(method);
        MethodRef top = method;
        for (int hop = 0; hop < MAX_HOPS; hop++) {
            List<Fact<MethodRef>> enclosing = CodeTypes.ENCLOSING.rows(top, facts).facts();
            if (enclosing.isEmpty()) {
                break;
            }
            if (enclosing.size() > 1) {
                return new Read(partial(List.of(), "more than one method writes the lambda " + top.render(), at), true);
            }
            top = enclosing.getFirst().value();
            writers.add(top);
        }
        MethodRef outermost = top;
        List<Fact<Bean>> rows = new ArrayList<>();
        List<String> unread = new ArrayList<>();
        for (Fact<Bean> row : facts.rows(BeanFacts.BEAN)) {
            if (row.truth() == Tri.FALSE) {
                continue;
            }
            Bean bean = row.value();
            Tri customizer = subtype(bean.beanClass(), SpringSecurity.WEB_SECURITY_CUSTOMIZER, index, facts);
            Tri configurer = subtype(bean.beanClass(), SpringSecurity.WEB_SECURITY_CONFIGURER, index, facts);
            if (customizer == Tri.FALSE && configurer == Tri.FALSE) {
                continue;
            }
            Objects objects = objects(bean, index, facts);
            boolean runs = objects.bodies().stream().anyMatch(writers::contains)
                    || bean.factoryCode(index.hierarchy()).filter(writers::contains).isPresent()
                    || objects.classes().stream().anyMatch(type -> entry(type, outermost, customizer, configurer, index));
            if (runs) {
                Tri truth = row.truth().and(customizer.or(configurer));
                // No evidence of its own: a sure binding says nothing a row needs, and enabled(b) gives a condition's reason.
                rows.add(truth == Tri.TRUE ? Fact.of(bean) : Fact.of(bean, new Evidence("whether " + bean.name()
                        + " is a registered WebSecurityCustomizer or WebSecurityConfigurer isn't known", bean.source())).withTruth(truth));
            } else if (objects.unknown().isPresent()) {
                unread.add(bean.name() + " (" + objects.unknown().get() + ")");
            }
        }
        if (rows.isEmpty() && !unread.isEmpty()) {
            return new Read(partial(List.of(), "whether a customizer bean runs " + method.render() + " isn't known: what "
                    + String.join(", ", unread) + " is can't be read", at), true);
        }
        return new Read(new Rows<>(rows, Completeness.COMPLETE, List.of(), List.of()), !unread.isEmpty());
    }

    private static Rows<Bean> partial(List<Fact<Bean>> rows, String why, Location at) {
        return new Rows<>(rows, Completeness.PARTIAL, List.of(Diagnostic.info("CUSTOMIZER_UNREAD", why, at)), List.of());
    }

    /**
     * Whether {@code top} is the method Spring calls on an object of class {@code type}: {@code customize} for a
     * customizer, {@code init} or {@code configure} for a configurer, as {@code type}'s hierarchy resolves it.
     */
    private static boolean entry(TypeName type, MethodRef top, Tri customizer, Tri configurer, CodeIndex index) {
        boolean named = customizer != Tri.FALSE && top.name().equals("customize")
                || configurer != Tri.FALSE && (top.name().equals("init") || top.name().equals("configure"));
        if (!named) {
            return false;
        }
        return index.hierarchy().resolve(type, top.key()).map(MethodInfo::ref).filter(top::equals).isPresent();
    }

    /** What the bean's object is, memoised per bean. */
    private static Objects objects(Bean bean, CodeIndex index, FactAccess facts) {
        Map<Bean, Objects> memo = facts.memo(OBJECTS_MEMO, ConcurrentHashMap::new);
        return memo.computeIfAbsent(bean, key -> readObjects(key, index, facts));
    }

    private static Objects readObjects(Bean bean, CodeIndex index, FactAccess facts) {
        if (bean.kind() != Bean.Kind.BEAN_METHOD || bean.factoryMethod().isEmpty()) {
            return new Objects(Set.of(), Set.of(bean.beanClass()), Optional.empty());
        }
        Optional<Val> returned = Summaries.of(index).summary(bean.factoryCode(index.hierarchy()).orElseThrow()).flatMap(Summary::returned);
        Set<MethodRef> bodies = new LinkedHashSet<>();
        Set<TypeName> classes = new LinkedHashSet<>();
        if (returned.isPresent() && read(returned.get(), bodies, classes)) {
            return new Objects(bodies, classes, Optional.empty());
        }
        // Not a function or a new object: the class objectClass(b) reads, where it reads one.
        Fact<TypeName> objectClass = BeanOrder.objectClass(bean, facts);
        if (objectClass.value() != null && objectClass.truth() == Tri.TRUE
                && index.type(objectClass.value()).filter(type -> !type.isInterface() && !type.is(java.lang.reflect.AccessFlag.ABSTRACT)).isPresent()) {
            return new Objects(Set.of(), Set.of(objectClass.value()), Optional.empty());
        }
        return new Objects(Set.of(), Set.of(), Optional.of("its @Bean method returns "
                + returned.map(Val::render).orElse("a value the code doesn't show")));
    }

    /** The function bodies and new objects a value may be; false if it may be anything else. */
    private static boolean read(Val value, Set<MethodRef> bodies, Set<TypeName> classes) {
        return switch (value) {
            case Val.Fn fn -> bodies.add(fn.impl()) || true;
            case Val.Obj obj -> classes.add(obj.type()) || true;
            case Val.OneOf oneOf -> oneOf.options().stream().allMatch(option -> read(option, bodies, classes));
            default -> false;
        };
    }

    private static Tri subtype(TypeName type, Symbol symbol, CodeIndex index, FactAccess facts) {
        Tri any = Tri.FALSE;
        for (String name : AnnotationFacts.names(symbol, facts.scan())) {
            any = any.or(index.hierarchy().isSubtype(type, TypeName.of(name)));
        }
        return any;
    }
}
