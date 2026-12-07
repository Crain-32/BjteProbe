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
     * How a flow's waypoints combine, each named by its index in {@link Request#through()}: a waypoint, waypoints crossed
     * in order ({@code through a through b}), or alternatives of which a route crosses at least one
     * ({@code through a or through b}).
     */
    public sealed interface Shape permits Leaf, InOrder, AnyOf {
        /** Every waypoint of {@code count}, crossed in order: the shape of waypoints written one after another. */
        static Shape inOrder(int count) {
            List<Shape> leaves = java.util.stream.IntStream.range(0, count).<Shape>mapToObj(Leaf::new).toList();
            return leaves.size() == 1 ? leaves.getFirst() : new InOrder(leaves);
        }
    }

    /** Waypoint {@code index} of the request's. */
    public record Leaf(int index) implements Shape {
    }

    /** These crossed in order. */
    public record InOrder(List<Shape> parts) implements Shape {
        public InOrder {
            parts = List.copyOf(parts);
        }
    }

    /** At least one of these crossed. */
    public record AnyOf(List<Shape> parts) implements Shape {
        public AnyOf {
            parts = List.copyOf(parts);
        }
    }

    /**
     * One flow to evaluate.
     *
     * @param subject a {@link MemberRef.Field}, or a type symbol for every field of the class
     * @param through the waypoints, as written: methods (a call of one) or call sites the value must cross between the
     *                source and the sink
     * @param shape   how they combine; with no waypoints, an empty {@link InOrder}
     * @param param   the sink's parameter, when the statement pins one
     * @param returns whether the sink is its methods' returns rather than their parameters
     */
    public record Request(Object subject, Optional<Endpoint> source, List<Endpoint> through, Shape shape, Optional<Endpoint> sink,
            Optional<Integer> param, boolean returns) {
        public Request {
            through = List.copyOf(through);
        }

        /** Waypoints crossed in the order given. */
        public Request(Object subject, Optional<Endpoint> source, List<Endpoint> through, Optional<Endpoint> sink, Optional<Integer> param,
                boolean returns) {
            this(subject, source, through, Shape.inOrder(through.size()), sink, param, returns);
        }

        public Request(Object subject, Optional<Endpoint> source, Optional<Endpoint> sink, Optional<Integer> param, boolean returns) {
            this(subject, source, List.of(), sink, param, returns);
        }

        public Request(Object subject, Optional<Endpoint> source, Optional<Endpoint> sink, Optional<Integer> param) {
            this(subject, source, sink, param, false);
        }
    }

    /** What the schema runs for a {@code flow}: the rows for one request. */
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
    private final Optional<Attr<R, ? extends List<?>>> waypoints;
    private final Impl<R> impl;

    private FlowDef(EntityType<R> row, QType<?> methods, Optional<QType<?>> parameters, Optional<QType<?>> calls,
            Optional<Attr<R, ? extends List<?>>> waypoints, Impl<R> impl) {
        this.row = row;
        this.methods = methods;
        this.parameters = parameters;
        this.calls = calls;
        this.waypoints = waypoints;
        this.impl = impl;
    }

    /**
     * @param row     the rows' type
     * @param methods the type of the values a definition or subquery endpoint must select
     */
    public static <R> FlowDef<R> of(EntityType<R> row, QType<?> methods, Impl<R> impl) {
        return new FlowDef<>(row, methods, Optional.empty(), Optional.empty(), Optional.empty(), impl);
    }

    /** The same flow, whose sources may also be rows of {@code parameters}: values entering their methods. */
    public FlowDef<R> withParameters(QType<?> parameters) {
        return new FlowDef<>(row, methods, Optional.of(parameters), calls, waypoints, impl);
    }

    /** The same flow, whose waypoints ({@code through}) may also be rows of {@code calls}: call sites the value crosses. */
    public FlowDef<R> withCalls(QType<?> calls) {
        return new FlowDef<>(row, methods, parameters, Optional.of(calls), waypoints, impl);
    }

    /**
     * The same flow, whose rows say which call crossed each waypoint: {@code waypoints}' element {@code i} is the call
     * crossed at the request's waypoint {@code i}, or null where the route crossed none (an alternative it didn't take).
     * A waypoint named in the statement ({@code through e as n}) reads it.
     */
    public FlowDef<R> withWaypoints(Attr<R, ? extends List<?>> waypoints) {
        if (!(waypoints.type() instanceof ListType<?>)) {
            throw new IllegalArgumentException("A flow's waypoints are a list attribute, not " + waypoints.type().name());
        }
        return new FlowDef<>(row, methods, parameters, calls, Optional.of(waypoints), impl);
    }

    /** The rows' attribute saying which call crossed each waypoint, if the schema has one. */
    public Optional<Attr<R, ? extends List<?>>> waypoints() {
        return waypoints;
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
