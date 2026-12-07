package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Symbol.MethodSym;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Call;
import dev.crain.bjteprobe.spring.vocabulary.SpringWebFn;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * A router function's {@code RequestPredicate}, read from its value as a tree: {@code RequestPredicates}' factories are
 * leaves, {@code and}, {@code or} and {@code negate} its nodes. A value that is none of these (a parameter, a field, a
 * lambda, the application's own predicate, a call nothing models) is an {@link Unread} leaf: what it matches isn't known,
 * and whatever reads the tree treats it as matching any request (an upper bound), never as matching none.
 *
 * <p>It renders as the code chains it: {@code GET("/orders/{id}").and(accept(MediaType.APPLICATION_JSON))},
 * {@code path("/internal/**").negate()}, {@code ?(p0(predicate))} for an unread leaf.
 */
public sealed interface RoutePredicate {
    String render();

    /** {@code all()}: every request. */
    record All() implements RoutePredicate {
        @Override
        public String render() {
            return "all()";
        }
    }

    /** {@code path(pattern)}: a path pattern, for any method. */
    record Path(Val pattern) implements RoutePredicate {
        @Override
        public String render() {
            return "path(" + text(pattern) + ")";
        }
    }

    /**
     * An HTTP method, with a path or for any path: {@code GET("/a")}, a builder's {@code GET(handler)} (no pattern), or
     * {@code method(HttpMethod.GET)}, whose method is the constant's name.
     */
    record Verb(String method, Optional<Val> pattern) implements RoutePredicate {
        @Override
        public String render() {
            return pattern.map(path -> method + "(" + text(path) + ")").orElse("method(" + method + ")");
        }
    }

    /** {@code method(m)} or {@code methods(m...)} given values: an {@code HttpMethod} constant names one. */
    record Methods(List<Val> methods) implements RoutePredicate {
        public Methods {
            methods = List.copyOf(methods);
        }

        @Override
        public String render() {
            return "methods(" + methods.stream().map(RoutePredicate::text).collect(Collectors.joining(", ")) + ")";
        }
    }

    /** {@code accept(types...)}: the media types the request accepts. */
    record Accept(List<Val> types) implements RoutePredicate {
        public Accept {
            types = List.copyOf(types);
        }

        @Override
        public String render() {
            return "accept(" + types.stream().map(RoutePredicate::text).collect(Collectors.joining(", ")) + ")";
        }
    }

    /** {@code contentType(types...)}: the request's content type. */
    record ContentType(List<Val> types) implements RoutePredicate {
        public ContentType {
            types = List.copyOf(types);
        }

        @Override
        public String render() {
            return "contentType(" + types.stream().map(RoutePredicate::text).collect(Collectors.joining(", ")) + ")";
        }
    }

    /**
     * MVC's {@code param(name, value)}, WebFlux's {@code queryParam(name, value)}: a value given as text, or a
     * {@code Predicate<String>} ({@code test}), which needs the parameter present.
     */
    record Param(String method, Val name, Val test) implements RoutePredicate {
        @Override
        public String render() {
            return method + "(" + text(name) + ", " + text(test) + ")";
        }
    }

    /** {@code headers(Predicate<Headers>)}: what it tests isn't read. */
    record Headers(Val test) implements RoutePredicate {
        @Override
        public String render() {
            return "headers(" + text(test) + ")";
        }
    }

    /** {@code pathExtension(extension | Predicate<String>)}. */
    record PathExtension(Val extension) implements RoutePredicate {
        @Override
        public String render() {
            return "pathExtension(" + text(extension) + ")";
        }
    }

    /** {@code version(Object)}: an API version (Framework 7.0 on). */
    record Version(Val version) implements RoutePredicate {
        @Override
        public String render() {
            return "version(" + text(version) + ")";
        }
    }

    /** {@code left.and(right)}. */
    record And(RoutePredicate left, RoutePredicate right) implements RoutePredicate {
        @Override
        public String render() {
            return left.render() + ".and(" + right.render() + ")";
        }
    }

    /** {@code left.or(right)}. */
    record Or(RoutePredicate left, RoutePredicate right) implements RoutePredicate {
        @Override
        public String render() {
            return left.render() + ".or(" + right.render() + ")";
        }
    }

    /** {@code predicate.negate()}. */
    record Not(RoutePredicate predicate) implements RoutePredicate {
        @Override
        public String render() {
            return predicate.render() + ".negate()";
        }
    }

    /** A predicate whose value isn't read: what it matches isn't known. */
    record Unread(Val value) implements RoutePredicate {
        @Override
        public String render() {
            return "?(" + value.render() + ")";
        }
    }

    /**
     * {@code value} read as a predicate of {@code fn}'s stack: {@code RequestPredicates}' factories, and {@code and},
     * {@code or} and {@code negate} on a predicate. Varargs are spread.
     */
    static RoutePredicate read(Val value, SpringWebFn fn) {
        if (!(value instanceof Val.Call made)) {
            return new Unread(value);
        }
        String name = made.method().name();
        TypeName owner = made.method().owner();
        List<Val> args = spread(made.args());
        if (made.receiver().isEmpty() && Readings.is(owner, fn.requestPredicates)) {
            if (named(name, fn.all) && args.isEmpty()) {
                return new All();
            }
            if (named(name, fn.path) && args.size() == 1) {
                return new Path(args.getFirst());
            }
            if (named(name, fn.verbs) && args.size() == 1) {
                return new Verb(name, Optional.of(args.getFirst()));
            }
            if (named(name, fn.method) && !args.isEmpty()) {
                return methods(args);
            }
            if (named(name, fn.accept)) {
                return new Accept(args);
            }
            if (named(name, fn.contentType)) {
                return new ContentType(args);
            }
            if (named(name, fn.param) && args.size() == 2) {
                return new Param(name, args.get(0), args.get(1));
            }
            if (named(name, fn.headers) && args.size() == 1) {
                return new Headers(args.getFirst());
            }
            if (named(name, fn.pathExtension) && args.size() == 1) {
                return new PathExtension(args.getFirst());
            }
            if (named(name, fn.version) && args.size() == 1) {
                return new Version(args.getFirst());
            }
            return new Unread(value);
        }
        if (made.receiver().isPresent() && (Readings.is(owner, fn.requestPredicate) || Readings.is(owner, fn.requestPredicates))) {
            RoutePredicate receiver = read(made.receiver().get(), fn);
            if (named(name, fn.predicateAnd) && args.size() == 1) {
                return new And(receiver, read(args.getFirst(), fn));
            }
            if (named(name, fn.predicateOr) && args.size() == 1) {
                return new Or(receiver, read(args.getFirst(), fn));
            }
            if (named(name, fn.predicateNegate) && args.isEmpty()) {
                return new Not(receiver);
            }
        }
        return new Unread(value);
    }

    /** {@code method(HttpMethod.GET)}: a {@link Verb} when it names one constant, otherwise the values. */
    private static RoutePredicate methods(List<Val> args) {
        if (args.size() == 1 && Readings.constant(args.getFirst()) instanceof String constant) {
            return new Verb(constant.toUpperCase(Locale.ROOT), Optional.empty());
        }
        return new Methods(args);
    }

    /** The patterns its leaves name ({@code path}, {@code GET("/a")}), in order. */
    default List<Val> patterns() {
        List<Val> all = new ArrayList<>();
        collect(this, all, new ArrayList<>());
        return List.copyOf(all);
    }

    /** The HTTP methods its leaves name, in order: {@code GET} for {@code GET("/a")}; a method value as written. */
    default List<String> methodNames() {
        List<String> all = new ArrayList<>();
        collect(this, new ArrayList<>(), all);
        return List.copyOf(all);
    }

    private static void collect(RoutePredicate predicate, List<Val> patterns, List<String> methods) {
        switch (predicate) {
            case Path path -> patterns.add(path.pattern());
            case Verb verb -> {
                verb.pattern().ifPresent(patterns::add);
                if (!methods.contains(verb.method())) {
                    methods.add(verb.method());
                }
            }
            case Methods many -> many.methods().forEach(value -> {
                String name = Readings.constant(value);
                String shown = name != null ? name : value.render();
                if (!methods.contains(shown)) {
                    methods.add(shown);
                }
            });
            case And and -> {
                collect(and.left(), patterns, methods);
                collect(and.right(), patterns, methods);
            }
            case Or or -> {
                collect(or.left(), patterns, methods);
                collect(or.right(), patterns, methods);
            }
            case Not not -> collect(not.predicate(), patterns, methods);
            default -> {
            }
        }
    }

    /** Every value its leaves hold, the attributes' readings take: patterns, methods, media types, parameters. */
    default List<Val> values() {
        List<Val> all = new ArrayList<>();
        values(this, all);
        return List.copyOf(all);
    }

    private static void values(RoutePredicate predicate, List<Val> out) {
        switch (predicate) {
            case All all -> {
            }
            case Path path -> out.add(path.pattern());
            case Verb verb -> verb.pattern().ifPresent(out::add);
            case Methods many -> out.addAll(many.methods());
            case Accept accept -> out.addAll(accept.types());
            case ContentType type -> out.addAll(type.types());
            case Param param -> {
                out.add(param.name());
                out.add(param.test());
            }
            case Headers headers -> out.add(headers.test());
            case PathExtension extension -> out.add(extension.extension());
            case Version version -> out.add(version.version());
            case And and -> {
                values(and.left(), out);
                values(and.right(), out);
            }
            case Or or -> {
                values(or.left(), out);
                values(or.right(), out);
            }
            case Not not -> values(not.predicate(), out);
            case Unread unread -> out.add(unread.value());
        }
    }

    /** A value as a predicate shows it: text quoted, a constant by its class and name, anything else as dataflow renders it. */
    static String text(Val value) {
        String text = Readings.text(value);
        return text != null ? "\"" + text + "\"" : value.render();
    }

    private static boolean named(String name, MethodSym method) {
        return method.candidates().stream().map(Candidate::name).anyMatch(name::equals);
    }

    private static List<Val> spread(List<Val> args) {
        if (args.isEmpty()) {
            return args;
        }
        List<Val> spread = new ArrayList<>(args.subList(0, args.size() - 1));
        spread.addAll(Call.elements(args.getLast()));
        return List.copyOf(spread);
    }
}
