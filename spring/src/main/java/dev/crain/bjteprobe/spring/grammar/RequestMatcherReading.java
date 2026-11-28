package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.MatcherKind;
import dev.crain.bjteprobe.spring.vocabulary.JakartaEe;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * What a {@code RequestMatcher} argument was built as, read from its value: a constructor ({@code new
 * AntPathRequestMatcher("/a/**", "GET")}) or a factory whose declared result is a matcher type
 * ({@code AntPathRequestMatcher.antMatcher(..)}, {@code PathPatternRequestMatcher.withDefaults().matcher(..)}). Its kind is
 * the matcher type's; its HTTP method is an {@code HttpMethod} argument, or the second {@code String} of the Ant and
 * Regex constructors; its patterns are the other {@code String} arguments (the dispatcher types, for a
 * {@code DispatcherTypeRequestMatcher}). Anything else is {@link MatcherKind#CUSTOM} when its type shows (another
 * class, a lambda) and {@link MatcherKind#UNDETERMINED} when it doesn't (a parameter, a field, a call declared to return
 * the {@code RequestMatcher} interface); either keeps the value itself as its pattern, and the type it shows.
 */
final class RequestMatcherReading {
    /** A matcher as read: its kind, HTTP method, patterns, and for a custom or undetermined one the type its value shows. */
    record Read(MatcherKind kind, Optional<Val> httpMethod, List<Val> patterns, Optional<TypeName> type) {
    }

    private static final Map<TypeSym, MatcherKind> KINDS = new LinkedHashMap<>();

    static {
        KINDS.put(SpringSecurity.ANT_PATH_REQUEST_MATCHER, MatcherKind.ANT);
        KINDS.put(SpringSecurity.MVC_REQUEST_MATCHER, MatcherKind.MVC);
        KINDS.put(SpringSecurity.REGEX_REQUEST_MATCHER, MatcherKind.REGEX);
        KINDS.put(SpringSecurity.PATH_PATTERN_REQUEST_MATCHER, MatcherKind.PATH_PATTERN);
        KINDS.put(SpringSecurity.DISPATCHER_TYPE_REQUEST_MATCHER, MatcherKind.DISPATCHER_TYPE);
    }

    private RequestMatcherReading() {
    }

    /**
     * The matchers passed to {@code requestMatchers(RequestMatcher...)} and the like, as one: their common kind, or
     * UNDETERMINED when they differ.
     */
    static Read all(List<Val> matchers, Site site) {
        return all(matchers, matcher -> one(matcher, site));
    }

    /**
     * Matchers read by {@code one}, as one, by the same rules: the reactive {@code ServerWebExchangeMatcher}s
     * ({@link ExchangeMatcherReading}) are combined so too.
     */
    static Read all(List<Val> matchers, Function<Val, Read> one) {
        List<Read> reads = matchers.stream().map(one).toList();
        if (reads.size() == 1) {
            return reads.getFirst();
        }
        MatcherKind kind = reads.stream().map(Read::kind).distinct().count() == 1 ? reads.getFirst().kind() : MatcherKind.UNDETERMINED;
        if (kind == MatcherKind.UNDETERMINED || kind == MatcherKind.CUSTOM) {
            return new Read(kind, Optional.empty(), matchers, Optional.empty());
        }
        Optional<Val> method = reads.stream().map(Read::httpMethod).distinct().count() == 1 ? reads.getFirst().httpMethod() : Optional.empty();
        if (method.isEmpty() && reads.stream().anyMatch(read -> read.httpMethod().isPresent())) {
            // Different methods per matcher: one effect can't say which pattern has which, so keep the matchers.
            return new Read(MatcherKind.UNDETERMINED, Optional.empty(), matchers, Optional.empty());
        }
        return new Read(kind, method, reads.stream().flatMap(read -> read.patterns().stream()).toList(), Optional.empty());
    }

    /** One matcher value. */
    static Read one(Val matcher, Site site) {
        TypeName type;
        List<Val> args;
        List<JvmType> parameters;
        boolean constructed;
        switch (matcher) {
            case Val.Obj obj -> {
                type = obj.type();
                args = obj.args();
                parameters = JvmType.parameters(obj.constructor().descriptor());
                constructed = true;
            }
            case Val.Call made when JvmType.returnType(made.method().descriptor()) instanceof JvmType.Reference returned -> {
                type = returned.name();
                args = made.args();
                parameters = JvmType.parameters(made.method().descriptor());
                constructed = false;
            }
            case Val.Fn fn -> {
                return new Read(MatcherKind.CUSTOM, Optional.empty(), List.of(matcher), Readings.typeOf(matcher, site));
            }
            default -> {
                return new Read(MatcherKind.UNDETERMINED, Optional.empty(), List.of(matcher), Readings.typeOf(matcher, site));
            }
        }
        Optional<MatcherKind> kind = KINDS.entrySet().stream().filter(entry -> Readings.is(type, entry.getKey())).map(Map.Entry::getValue)
                .findFirst();
        if (kind.isEmpty()) {
            boolean unseen = Readings.is(type, SpringSecurity.REQUEST_MATCHER);
            return new Read(unseen ? MatcherKind.UNDETERMINED : MatcherKind.CUSTOM, Optional.empty(), List.of(matcher), Optional.of(type));
        }
        Optional<Val> httpMethod = Optional.empty();
        List<Val> strings = new ArrayList<>();
        List<Val> dispatcherTypes = new ArrayList<>();
        for (int i = 0; i < args.size() && i < parameters.size(); i++) {
            if (!(parameters.get(i) instanceof JvmType.Reference reference)) {
                continue;
            }
            if (Readings.is(reference.name(), SpringFramework.HTTP_METHOD)) {
                httpMethod = Optional.of(args.get(i));
            } else if (reference.name().binaryName().equals("java.lang.String")) {
                strings.add(args.get(i));
            } else if (Readings.is(reference.name(), JakartaEe.DISPATCHER_TYPE)) {
                dispatcherTypes.add(args.get(i));
            }
        }
        // new AntPathRequestMatcher(pattern, httpMethod, ..) and new RegexRequestMatcher(pattern, httpMethod, ..).
        if (constructed && (kind.get() == MatcherKind.ANT || kind.get() == MatcherKind.REGEX) && strings.size() > 1) {
            Val method = strings.get(1);
            // A null method (new RegexRequestMatcher(pattern, null)) matches every method.
            httpMethod = method instanceof Val.Const constant && constant.value() == null ? Optional.empty() : Optional.of(method);
            strings = List.of(strings.getFirst());
        }
        return new Read(kind.get(), httpMethod, kind.get() == MatcherKind.DISPATCHER_TYPE ? dispatcherTypes : strings, Optional.empty());
    }
}
