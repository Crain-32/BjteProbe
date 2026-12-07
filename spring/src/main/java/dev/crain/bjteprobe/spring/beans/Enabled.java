package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.spring.autoconfig.AutoConfigFacts;
import dev.crain.bjteprobe.spring.environment.ConfigAssumptions;
import dev.crain.bjteprobe.spring.environment.ConfigView;
import dev.crain.bjteprobe.spring.platform.WebApplication;
import dev.crain.bjteprobe.spring.platform.WebApplication.WebApplicationType;
import dev.crain.bjteprobe.spring.platform.WebApplicationTypes;
import dev.crain.bjteprobe.spring.spel.SpelFacts;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Whether a bean's conditions hold, with the configuration as {@link ConfigView} knows it under a statement's
 * assumptions:
 *
 * <ul>
 *   <li>{@code @Profile}: the active profiles, when they are known; UNKNOWN otherwise.</li>
 *   <li>{@code @ConditionalOnProperty}: the property's value. A property the files don't set is settled by
 *       {@code matchIfMissing} (false unless written), a default written in the code, with no assumption. UNKNOWN
 *       while the profiles that could set it are undecided, or when its value is (a placeholder nothing resolves, a
 *       circular one).</li>
 *   <li>{@code @ConditionalOnExpression}: the SpEL expression, evaluated after its placeholders are resolved
 *       ({@link SpelFacts#condition}); UNKNOWN when it reads what only the runtime knows.</li>
 *   <li>{@code @ConditionalOnWebApplication}: the web application type, {@code spring.main.web-application-type} when the
 *       config files set it, else what Boot deduces from the classpath ({@link WebApplicationTypes}); {@code type = ANY}
 *       (the default) holds for SERVLET and REACTIVE, {@code SERVLET} and {@code REACTIVE} for that type only. A
 *       property the files don't set leaves the deduction to decide, with no assumption (defaults decide unless a
 *       declaration overrides them). UNKNOWN while the profiles that could set it are undecided, when its value isn't a
 *       type, or when the scan has no deduction (no Boot body for its version).</li>
 *   <li>{@code @ConditionalOnBooleanProperty} (Boot 3.5): as {@code @ConditionalOnProperty} with the boolean
 *       {@code havingValue} (true unless written) as the value required. A repeated {@code @ConditionalOnProperty} is
 *       a condition each time it is written.</li>
 *   <li>{@code @ConditionalOnNotWebApplication}: the web application type, read as above, is NONE.</li>
 *   <li>{@code @ConditionalOnClass}: TRUE where the statement assumes every class it names is an auto-configuration
 *       Boot applies ({@code autoconfigured(..)}), so it is there: by its binary name, or by its simple name where the
 *       scan has the class; UNKNOWN otherwise, as any other.</li>
 *   <li>Any other condition, a bare {@code @Conditional(X.class)} included, depends on the running application:
 *       UNKNOWN.</li>
 *   <li>An annotation that can't be read through ({@link Condition#readable()} false) may be a condition: UNKNOWN.</li>
 * </ul>
 *
 * A bean of one of the application's auto-configurations (the class Boot registers, or a {@code @Bean} method it
 * declares) is FALSE where the statement assumes Boot doesn't apply it ({@code notAutoconfigured(..)}), and the
 * auto-configuration's own bean TRUE where it assumes Boot does ({@code autoconfigured(..)}: it is applied, so its
 * conditions held).
 *
 * Each outcome lists the assumptions it relied on. Conditions combine with {@code and}: a FALSE one decides alone.
 */
public final class Enabled {
    private Enabled() {
    }

    public static Fact<Tri> of(Bean bean, FactAccess facts, Collection<? extends Assumption> assumptions) {
        Optional<Fact<Tri>> assumed = autoconfigured(bean, facts, assumptions);
        if (assumed.isPresent()) {
            return assumed.get();
        }
        Fact<Tri> result = Fact.of(Tri.TRUE);
        for (Condition condition : bean.conditions()) {
            Fact<Tri> outcome = holds(condition, bean.source(), facts, assumptions);
            if (outcome.value() == Tri.FALSE) {
                return outcome;
            }
            result = result.and(outcome).withValue(result.value().and(outcome.value()));
        }
        return result;
    }

    public static Fact<Tri> holds(Condition condition, Location at, FactAccess facts, Collection<? extends Assumption> assumptions) {
        ConfigView view = ConfigView.of(facts, assumptions);
        String type = condition.annotation().binaryName();
        String name = "@" + condition.annotation().simpleName();
        if (!condition.readable()) {
            return Fact.of(Tri.UNKNOWN, new Evidence(name + " can't be read through: its class isn't in the scan, whose libraries are "
                    + "incomplete, so it may be a condition", at));
        }
        if (names(facts.scan(), SpringFramework.PROFILE).contains(type)) {
            List<String> expressions = strings(condition.attributes(), "value");
            String written = name + expressions.stream().map(expression -> '"' + expression + '"')
                    .collect(java.util.stream.Collectors.joining(", ", "(", ")"));
            if (expressions.isEmpty()) {
                // Profiles.of refuses it: the application doesn't start (StartupRefused), so the bean is never defined.
                return Fact.of(Tri.FALSE, new Evidence(written + " names no profile expression, which Spring refuses at startup", at));
            }
            return view.profilesMatch(expressions, written, at);
        }
        if (names(facts.scan(), SpringBoot.CONDITIONAL_ON_PROPERTY).contains(type)) {
            return onProperty(condition.attributes(), at, view);
        }
        if (names(facts.scan(), SpringBoot.CONDITIONAL_ON_BOOLEAN_PROPERTY).contains(type)) {
            // OnPropertyCondition with the boolean as the value required (true unless written), matched ignoring case.
            Map<String, AnnotationValue> attributes = new java.util.HashMap<>(condition.attributes());
            boolean having = !(attributes.get("havingValue") instanceof AnnotationValue.Prim(Boolean flag)) || flag;
            attributes.put("havingValue", new AnnotationValue.Str(String.valueOf(having)));
            return onProperty(attributes, at, view);
        }
        if (names(facts.scan(), SpringBoot.CONDITIONAL_ON_WEB_APPLICATION).contains(type)) {
            // The attribute defaults to ANY; javac writes no default into the class file, so a missing one is that.
            String wanted = condition.attributes().get("type") instanceof AnnotationValue.EnumConst constant ? constant.name() : "ANY";
            return onWebApplication(wanted, "@ConditionalOnWebApplication(type=" + wanted + ")", at, facts, view);
        }
        if (names(facts.scan(), SpringBoot.CONDITIONAL_ON_NOT_WEB_APPLICATION).contains(type)) {
            return onWebApplication("NONE", "@ConditionalOnNotWebApplication", at, facts, view);
        }
        if (names(facts.scan(), SpringBoot.CONDITIONAL_ON_EXPRESSION).contains(type)) {
            // The attribute defaults to "true"; javac writes no default into the class file, so a missing one is that.
            String expression = strings(condition.attributes(), "value").stream().findFirst().orElse("true");
            return SpelFacts.condition(facts, view, expression, name + "(\"" + expression + "\")", at);
        }
        if (names(facts.scan(), SpringBoot.CONDITIONAL_ON_CLASS).contains(type)) {
            Optional<Fact<Tri>> assumed = onClass(condition.attributes(), at, facts, assumptions);
            if (assumed.isPresent()) {
                return assumed.get();
            }
        }
        return Fact.of(Tri.UNKNOWN, new Evidence(name + " is decided by the running application", at));
    }

    /**
     * What an {@code autoconfigured(..)} or {@code notAutoconfigured(..)} assumption says of {@code bean}: the auto-configuration
     * that registers it is Boot's to apply (the application registers it, or the bean is that class), and the statement
     * names it. Empty where none does.
     */
    private static Optional<Fact<Tri>> autoconfigured(Bean bean, FactAccess facts, Collection<? extends Assumption> assumptions) {
        if (assumptions.stream().noneMatch(ConfigAssumptions.Autoconfigured.class::isInstance)) {
            return Optional.empty();
        }
        String owner = (bean.kind() == Bean.Kind.AUTO_CONFIGURATION ? bean.beanClass() : bean.declaredBy()).binaryName();
        boolean registered = bean.kind() == Bean.Kind.AUTO_CONFIGURATION || facts.rows(AutoConfigFacts.REGISTRATION).stream()
                .anyMatch(row -> row.truth() != Tri.FALSE && row.value().className().equals(owner));
        if (!registered) {
            return Optional.empty();
        }
        Optional<ConfigAssumptions.Autoconfigured> naming = ConfigAssumptions.autoconfiguration(assumptions, Set.of(owner));
        if (naming.isEmpty() || naming.get().applied() && bean.kind() != Bean.Kind.AUTO_CONFIGURATION) {
            return Optional.empty();
        }
        String simple = owner.substring(Math.max(owner.lastIndexOf('.'), owner.lastIndexOf('$')) + 1);
        return Optional.of(Fact.of(Tri.of(naming.get().applied())).because(new Evidence(naming.get().applied()
                ? "Boot applies the auto-configuration " + simple + ", as assumed, so its conditions held"
                : "Boot doesn't apply the auto-configuration " + simple + ", as assumed, so it registers no bean", bean.source()))
                .assuming(List.of(naming.get())));
    }

    /**
     * Boot's OnClassCondition, as far as the statement's assumptions decide it: TRUE where every class it names is an
     * auto-configuration the statement assumes Boot applies. Empty otherwise.
     */
    private static Optional<Fact<Tri>> onClass(Map<String, AnnotationValue> attributes, Location at, FactAccess facts,
            Collection<? extends Assumption> assumptions) {
        List<String> classes = new java.util.ArrayList<>(strings(attributes, "name"));
        AnnotationValue value = attributes.get("value");
        for (AnnotationValue item : value instanceof AnnotationValue.Arr array ? array.values() : value == null ? List.<AnnotationValue>of() : List.of(value)) {
            if (item instanceof AnnotationValue.ClassLit(dev.crain.bjteprobe.code.JvmType.Reference(dev.crain.bjteprobe.code.TypeName name))) {
                classes.add(name.binaryName());
            }
        }
        if (classes.isEmpty()) {
            return Optional.empty();
        }
        TreeSet<Assumption> used = new TreeSet<>();
        dev.crain.bjteprobe.code.CodeIndex index = facts.scan().require(dev.crain.bjteprobe.code.CodeIndex.class);
        for (String name : classes) {
            Optional<ConfigAssumptions.Autoconfigured> naming = ConfigAssumptions.autoconfiguration(assumptions, Set.of(name));
            // A simple name names a class the scan has; another version's binary name (Boot 3's package, on Boot 4) only
            // when written out.
            if (naming.isEmpty() || !naming.get().applied()
                    || !naming.get().classes().contains(name) && index.type(dev.crain.bjteprobe.code.TypeName.of(name)).isEmpty()) {
                return Optional.empty();
            }
            used.add(naming.get());
        }
        return Optional.of(Fact.of(Tri.TRUE).because(new Evidence("@ConditionalOnClass names " + String.join(", ", classes)
                + ", auto-configurations Boot applies, as assumed", at)).assuming(used));
    }

    /** Boot's OnPropertyCondition: every named property must equal havingValue (or, without one, not be "false"). */
    private static Fact<Tri> onProperty(Map<String, AnnotationValue> attributes, Location at, ConfigView view) {
        String prefix = strings(attributes, "prefix").stream().findFirst().orElse("").strip();
        if (!prefix.isEmpty() && !prefix.endsWith(".")) {
            prefix = prefix + ".";
        }
        List<String> names = strings(attributes, "name").isEmpty() ? strings(attributes, "value") : strings(attributes, "name");
        String havingValue = strings(attributes, "havingValue").stream().findFirst().orElse("");
        boolean matchIfMissing = attributes.get("matchIfMissing") instanceof AnnotationValue.Prim(Boolean flag) && flag;
        Fact<Tri> result = Fact.of(Tri.TRUE);
        for (String name : names) {
            String key = prefix + name;
            Fact<Optional<String>> value = view.valueOrDefault(key);
            Fact<Tri> outcome;
            if (value.truth() != Tri.TRUE) {
                // The value's reasons, placed at the condition.
                outcome = new Fact<>(Tri.UNKNOWN, Tri.TRUE, value.completeness(),
                        value.evidence().stream().map(reason -> new Evidence(reason.fact(), at)).toList(), value.assumptions());
            } else if (value.value().isEmpty()) {
                outcome = value.withValue(Tri.of(matchIfMissing)).because(new Evidence(key + " is not set in the config files, and"
                        + " matchIfMissing is " + matchIfMissing, at));
            } else {
                String actual = value.value().get();
                boolean matches = havingValue.isEmpty() ? !actual.equalsIgnoreCase("false") : actual.equalsIgnoreCase(havingValue);
                outcome = value.withValue(Tri.of(matches)).because(new Evidence(key + "=" + actual
                        + (havingValue.isEmpty() ? "" : matches ? ", as required" : ", not " + havingValue), at));
            }
            if (outcome.value() == Tri.FALSE) {
                return outcome;
            }
            result = result.and(outcome).withValue(result.value().and(outcome.value()));
        }
        return result;
    }

    /**
     * Boot's OnWebApplicationCondition: whether the application context is a web one of the type asked for, which the web
     * application type decides. The condition's own class checks (GenericWebApplicationContext for SERVLET, HandlerResult
     * for REACTIVE) hold wherever the deduction gives that type. Where the property declares a type whose classes aren't
     * there, those class checks aren't read: the outcome is the type's alone.
     */
    /** Boot's OnWebApplicationCondition: {@code wanted} is ANY, SERVLET, REACTIVE, or NONE for a non-web application. */
    private static Fact<Tri> onWebApplication(String wanted, String written, Location at, FactAccess facts, ConfigView view) {
        String key = String.join(", ", facts.scan().vocabulary().resolve(SpringBoot.WEB_APPLICATION_TYPE_PROPERTY).names());
        Fact<Optional<String>> declared = view.valueOrDefault(key);
        if (declared.truth() != Tri.TRUE) {
            return new Fact<>(Tri.UNKNOWN, Tri.TRUE, declared.completeness(),
                    declared.evidence().stream().map(reason -> new Evidence(reason.fact(), at)).toList(), declared.assumptions());
        }
        if (declared.value().isPresent()) {
            String value = declared.value().get();
            Optional<WebApplicationType> type = Arrays.stream(WebApplicationType.values())
                    .filter(candidate -> candidate.name().equalsIgnoreCase(value.strip())).findFirst();
            if (type.isEmpty()) {
                return declared.withValue(Tri.UNKNOWN).because(new Evidence(written + ": " + key + "=" + value + " is not a web application type"
                        + " (NONE, SERVLET or REACTIVE)", at));
            }
            boolean matches = webMatches(wanted, type.get());
            return declared.withValue(Tri.of(matches)).because(new Evidence(written + ": " + key + "=" + value + (matches ? "" : ", not "
                    + wanted.toLowerCase(Locale.ROOT)), at));
        }
        List<Fact<WebApplication>> deduced = facts.rows(WebApplicationTypes.WEB_APPLICATION_TYPE).stream().filter(row -> row.truth() != Tri.FALSE)
                .toList();
        if (deduced.isEmpty()) {
            return Fact.of(Tri.UNKNOWN, new Evidence(written + ": the web application type Boot deduces is not known for this scan", at));
        }
        Tri outcome = null;
        Fact<Tri> result = declared.withValue(Tri.TRUE);
        for (Fact<WebApplication> row : deduced) {
            Tri matches = Tri.of(webMatches(wanted, row.value().type()));
            outcome = outcome == null || outcome == matches ? matches : Tri.UNKNOWN;
            result = result.and(row.withValue(matches).withTruth(Tri.TRUE).because(new Evidence(written + ": " + key + " is not set in the "
                    + "config files, so Boot's deduction decides: " + row.value().type() + (row.truth() == Tri.TRUE ? "" : ", maybe"), at)));
        }
        return result.withValue(outcome);
    }

    private static boolean webMatches(String wanted, WebApplicationType type) {
        return switch (wanted) {
            case "SERVLET" -> type == WebApplicationType.SERVLET;
            case "REACTIVE" -> type == WebApplicationType.REACTIVE;
            case "NONE" -> type == WebApplicationType.NONE;
            default -> type != WebApplicationType.NONE;
        };
    }

    static List<String> strings(Map<String, AnnotationValue> attributes, String attribute) {
        AnnotationValue value = attributes.get(attribute);
        List<AnnotationValue> values = value instanceof AnnotationValue.Arr array ? array.values() : value == null ? List.of() : List.of(value);
        return values.stream().filter(AnnotationValue.Str.class::isInstance).map(item -> ((AnnotationValue.Str) item).value()).toList();
    }

    /**
     * The spellings of an annotation that the scan's Framework version's post-processor reads, not merely those on the
     * classpath ({@link #names}): those whose candidate's version range holds the scan's version ({@code byVersion}:
     * TRUE), or may (UNKNOWN, where the version isn't known). {@code JakartaEe.RESOURCE}'s ranges are
     * {@code CommonAnnotationBeanPostProcessor}'s (javax to 6.0, jakarta from 6.0.0, javax again from 6.0.11 to 7.0),
     * and {@code JakartaEe.INJECT}'s {@code AutowiredAnnotationBeanPostProcessor}'s (javax to 7.0, jakarta from 6.0):
     * with both jars on 5.3's classpath, {@code @jakarta.annotation.Resource} is no injection point. The symbol's own
     * ranges are read here.
     */
    public static Set<String> processed(Scan scan, Tri version, Symbol... symbols) {
        Set<String> names = new TreeSet<>();
        for (Symbol symbol : symbols) {
            Set<String> present = scan.vocabulary().resolve(symbol).names();
            for (dev.crain.bjteprobe.core.Candidate candidate : symbol.candidates()) {
                if ((present.isEmpty() || present.contains(candidate.name()))
                        && scan.platform().in(candidate.component(), candidate.expected()) == version) {
                    names.add(candidate.name());
                }
            }
        }
        return names;
    }

    /** The symbol's spellings here; every candidate when none resolves (a missing library's annotations are still readable). */
    static Set<String> names(Scan scan, Symbol... symbols) {
        Set<String> names = new TreeSet<>();
        for (Symbol symbol : symbols) {
            names.addAll(scan.vocabulary().resolve(symbol).names());
            if (names.isEmpty()) {
                symbol.candidates().forEach(candidate -> names.add(candidate.name()));
            }
        }
        return names;
    }
}
