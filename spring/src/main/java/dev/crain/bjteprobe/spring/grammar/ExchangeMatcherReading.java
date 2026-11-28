package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Symbol.MethodSym;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Call;
import dev.crain.bjteprobe.spring.grammar.RequestMatcherReading.Read;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.MatcherKind;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurityReactive;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What a {@code ServerWebExchangeMatcher} argument was built as, read from its value, as {@link RequestMatcherReading}
 * reads a servlet {@code RequestMatcher}: {@code ServerWebExchangeMatchers.pathMatchers([HttpMethod,] patterns...)} and
 * {@code new PathPatternParserServerWebExchangeMatcher(pattern[, HttpMethod])} are {@link MatcherKind#PATH_PATTERN}, with
 * their HTTP method and patterns; {@code ServerWebExchangeMatchers.matchers(..)} is its matchers, combined as
 * {@link RequestMatcherReading#all} combines several. Anything else is {@link MatcherKind#CUSTOM} when its class shows
 * (another class constructed, a lambda, a call declared to return a class) and {@link MatcherKind#UNDETERMINED} when it
 * doesn't (a parameter, a field, a call declared to return the {@code ServerWebExchangeMatcher} interface, such as
 * {@code ServerWebExchangeMatchers.anyExchange()}); either keeps the value itself as its pattern, and the type it
 * shows.
 */
final class ExchangeMatcherReading {
    private ExchangeMatcherReading() {
    }

    /** The matchers passed to {@code matchers(..)}, as one. */
    static Read all(List<Val> matchers, Site site) {
        return RequestMatcherReading.all(matchers, matcher -> one(matcher, site));
    }

    /** One matcher value. */
    static Read one(Val matcher, Site site) {
        switch (matcher) {
            case Val.Call made when made.receiver().isEmpty() && Readings.is(made.method().owner(), SpringSecurityReactive.SERVER_WEB_EXCHANGE_MATCHERS)
                    && named(made.method().name(), SpringSecurityReactive.EXCHANGE_MATCHERS_PATH_MATCHERS) -> {
                List<JvmType> parameters = JvmType.parameters(made.method().descriptor());
                boolean limited = !parameters.isEmpty() && isHttpMethod(parameters.getFirst());
                List<Val> args = spread(made.args());
                return new Read(MatcherKind.PATH_PATTERN, limited ? Optional.of(args.getFirst()) : Optional.empty(),
                        limited ? args.subList(1, args.size()) : args, Optional.empty());
            }
            case Val.Call made when made.receiver().isEmpty() && Readings.is(made.method().owner(), SpringSecurityReactive.SERVER_WEB_EXCHANGE_MATCHERS)
                    && named(made.method().name(), SpringSecurityReactive.EXCHANGE_MATCHERS_MATCHERS) -> {
                return all(spread(made.args()), site);
            }
            case Val.Obj created when Readings.is(created.type(), SpringSecurityReactive.PATH_PATTERN_EXCHANGE_MATCHER) -> {
                List<JvmType> parameters = JvmType.parameters(created.constructor().descriptor());
                Optional<Val> method = Optional.empty();
                for (int i = 1; i < parameters.size() && i < created.args().size(); i++) {
                    if (isHttpMethod(parameters.get(i))) {
                        method = Optional.of(created.args().get(i));
                    }
                }
                return new Read(MatcherKind.PATH_PATTERN, method, created.args().isEmpty() ? List.of() : List.of(created.args().getFirst()),
                        Optional.empty());
            }
            case Val.Obj created -> {
                return new Read(MatcherKind.CUSTOM, Optional.empty(), List.of(matcher), Optional.of(created.type()));
            }
            case Val.Fn fn -> {
                return new Read(MatcherKind.CUSTOM, Optional.empty(), List.of(matcher), Readings.typeOf(matcher, site));
            }
            case Val.Call made when JvmType.returnType(made.method().descriptor()) instanceof JvmType.Reference returned -> {
                boolean unseen = Readings.is(returned.name(), SpringSecurityReactive.SERVER_WEB_EXCHANGE_MATCHER);
                return new Read(unseen ? MatcherKind.UNDETERMINED : MatcherKind.CUSTOM, Optional.empty(), List.of(matcher),
                        Optional.of(returned.name()));
            }
            default -> {
                return new Read(MatcherKind.UNDETERMINED, Optional.empty(), List.of(matcher), Readings.typeOf(matcher, site));
            }
        }
    }

    private static boolean named(String name, MethodSym method) {
        return method.candidates().stream().map(Candidate::name).anyMatch(name::equals);
    }

    private static boolean isHttpMethod(JvmType type) {
        return type instanceof JvmType.Reference reference && Readings.is(reference.name(), SpringFramework.HTTP_METHOD);
    }

    /** A static factory's arguments with a trailing varargs array spread, as {@link Call#spread()} spreads a call's. */
    private static List<Val> spread(List<Val> args) {
        if (args.isEmpty()) {
            return args;
        }
        List<Val> spread = new ArrayList<>(args.subList(0, args.size() - 1));
        spread.addAll(Call.elements(args.getLast()));
        return List.copyOf(spread);
    }
}
