package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Fact;
import java.util.List;
import java.util.Optional;

/**
 * What {@code flow} means: the function behind {@code flow <subject> source <endpoint> sink <endpoint> [param n]},
 * whose rows are of type {@code R}. The language checks and binds a flow like any relation ({@code from (flow ...) f});
 * which values flow where is for the schema that registers it, through dataflow.
 *
 * <p>A flow's subject is a field ({@link MemberRef.Field}, written {@code B#foo}) or a class (a type symbol, written
 * {@code B}), meaning every field of it. Its endpoints are methods: a reference ({@code A#x(..)}), or the rows of a
 * definition or subquery, which must be of type {@link #methods()}. A source may also be parameters, the rows of a
 * definition or subquery of type {@link #parameters()} when the schema has one: values entering those methods. A
 * sink is its methods' parameters, or with {@code return} ({@link Request#returns}) their returns, or such parameter
 * rows: values reaching those parameters as calls' arguments.
 */
public final class FlowDef<R> {
    /** A source or sink as the statement gives it. */
    public sealed interface Endpoint permits Ref, Methods, Parameters, Calls {
    }

    /** {@code A#x(..)}: the methods the reference matches, as the schema's matcher for it says. */
    public record Ref(MemberRef.Method method) implements Endpoint {
    }

    /** The rows of a definition or subquery: methods, each with what decided it. */
    public record Methods(List<Fact<?>> methods) implements Endpoint {
        public Methods {
            methods = List.copyOf(methods);
        }
    }

    /**
     * The rows of a definition or subquery selecting parameters: as a source, values entering their methods; as a sink,
     * values reaching them as calls' arguments.
     */
    public record Parameters(List<Fact<?>> parameters) implements Endpoint {
        public Parameters {
            parameters = List.copyOf(parameters);
        }
    }

    /** A waypoint's rows: call sites ({@link #calls()}), each with what decided it; the value crosses one of them. */
    public record Calls(List<Fact<?>> calls) implements Endpoint {
        public Calls {
            calls = List.copyOf(calls);
        }
    }

    /**
     * One flow to evaluate.
     *
     * @param subject a {@link MemberRef.Field}, or a type symbol for every field of the class
     * @param through the waypoints, in order: methods (a call of one) or call sites the value must cross between the
     *                source and the sink
     * @param param   the sink's parameter, when the statement pins one
     * @param returns whether the sink is its methods' returns rather than their parameters
     */
    public record Request(Object subject, Optional<Endpoint> source, List<Endpoint> through, Optional<Endpoint> sink, Optional<Integer> param,
            boolean returns) {
        public Request {
            through = List.copyOf(through);
        }

        public Request(Object subject, Optional<Endpoint> source, Optional<Endpoint> sink, Optional<Integer> param, boolean returns) {
            this(subject, source, List.of(), sink, param, returns);
        }

        public Request(Object subject, Optional<Endpoint> source, Optional<Endpoint> sink, Optional<Integer> param) {
            this(subject, source, sink, param, false);
        }
    }

    @FunctionalInterface
    public interface Impl<R> {
        /**
         * The rows: every flow that may happen. Their completeness says whether a missing row means no flow, or one
         * that may be hidden (behind a cut, a bound, or code nothing models); the settings read through
         * {@code context} are what the result says it was computed under.
         */
        Rows<R> evaluate(Request request, FunctionContext context);
    }

    private final EntityType<R> row;
    private final QType<?> methods;
    private final Optional<QType<?>> parameters;
    private final Optional<QType<?>> calls;
    private final Impl<R> impl;

    private FlowDef(EntityType<R> row, QType<?> methods, Optional<QType<?>> parameters, Optional<QType<?>> calls, Impl<R> impl) {
        this.row = row;
        this.methods = methods;
        this.parameters = parameters;
        this.calls = calls;
        this.impl = impl;
    }

    /**
     * @param row     the rows' type
     * @param methods the type of the values a definition or subquery endpoint must select
     */
    public static <R> FlowDef<R> of(EntityType<R> row, QType<?> methods, Impl<R> impl) {
        return new FlowDef<>(row, methods, Optional.empty(), Optional.empty(), impl);
    }

    /** The same flow, whose sources may also be rows of {@code parameters}: values entering their methods. */
    public FlowDef<R> withParameters(QType<?> parameters) {
        return new FlowDef<>(row, methods, Optional.of(parameters), calls, impl);
    }

    /** The same flow, whose waypoints ({@code through}) may also be rows of {@code calls}: call sites the value crosses. */
    public FlowDef<R> withCalls(QType<?> calls) {
        return new FlowDef<>(row, methods, parameters, Optional.of(calls), impl);
    }

    /** The type of the values a waypoint's rows may select instead of methods, if the schema has one. */
    public Optional<QType<?>> calls() {
        return calls;
    }

    public EntityType<R> row() {
        return row;
    }

    public QType<?> methods() {
        return methods;
    }

    /** The type of the values a source's rows may select instead of methods, if the schema has one. */
    public Optional<QType<?>> parameters() {
        return parameters;
    }

    public Rows<R> evaluate(Request request, FunctionContext context) {
        return impl.evaluate(request, context);
    }

    @Override
    public String toString() {
        return "flow: " + row.name();
    }
}
