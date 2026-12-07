package dev.crain.bjteprobe.query.tree;

import java.util.List;
import java.util.Optional;

/** A query: {@code from ... select ...}, {@code exists ...} or {@code flow ...}, with what it assumes. */
public sealed interface QueryNode extends Node permits QueryNode.Comprehension, QueryNode.Flow {
    List<Assume> assuming();

    /** The same query, assuming {@code assumptions} instead. */
    QueryNode assuming(List<Assume> assumptions);

    /** {@code from} and {@code exists}: bindings and a filter. */
    sealed interface Comprehension extends QueryNode permits Select, Exists {
        From from();
    }

    /**
     * {@code from ... [where ...] select c, ... [groupedBy k, ...] [orderedBy o, ...]}. With {@code groupedBy}, or a
     * {@code count()} column, a row is a group: each column is a {@code groupedBy} key or {@code count()}.
     *
     * @param groupedBy the keys rows are grouped by; empty when not grouped by anything
     * @param orderedBy the keys rows are ordered by, ascending, first one first; empty to keep the rows' order
     */
    record Select(From from, List<Expr> columns, List<Expr> groupedBy, List<Expr> orderedBy, List<Assume> assuming) implements Comprehension {
        public Select {
            columns = List.copyOf(columns);
            groupedBy = List.copyOf(groupedBy);
            orderedBy = List.copyOf(orderedBy);
            assuming = List.copyOf(assuming);
        }

        /** Neither grouped nor ordered. */
        public Select(From from, List<Expr> columns, List<Assume> assuming) {
            this(from, columns, List.of(), List.of(), assuming);
        }

        @Override
        public Select assuming(List<Assume> assumptions) {
            return new Select(from, columns, groupedBy, orderedBy, assumptions);
        }

        /** The same query, grouped by these keys after any it has. */
        public Select groupedBy(List<Expr> more) {
            List<Expr> keys = new java.util.ArrayList<>(groupedBy);
            keys.addAll(more);
            return new Select(from, columns, keys, orderedBy, assuming);
        }

        /** The same query, ordered by these keys after any it has. */
        public Select orderedBy(List<Expr> more) {
            List<Expr> keys = new java.util.ArrayList<>(orderedBy);
            keys.addAll(more);
            return new Select(from, columns, groupedBy, keys, assuming);
        }
    }

    /** {@code exists from ... where ...}, with its own {@code assuming}: a {@code Bool} answer. */
    record Exists(From from, List<Assume> assuming) implements Comprehension {
        public Exists {
            assuming = List.copyOf(assuming);
        }

        @Override
        public Exists assuming(List<Assume> assumptions) {
            return new Exists(from, assumptions);
        }
    }

    /**
     * {@code flow subject source endpoint [sink endpoint [param n | return]]} or
     * {@code flow subject sink endpoint [param n | return]}. The subject is a field ({@link Expr.FieldRef}) or a type
     * name, meaning every field of that class (or its values, for a class whose fields the scan can't read); a source
     * is where a value comes out of a method (its return), or, when it lists parameters, where one enters a method; a
     * sink is where a value goes into one (its parameters), or with {@code return}, where it leaves one.
     *
     * @param param   the sink's parameter, when pinned
     * @param through the waypoints between the source and the sink ({@code through e}, {@link Waypoints}), if any
     * @param returns whether the sink is its methods' returns ({@code sink ... return}); never with {@code param}
     */
    record Flow(Expr subject, Optional<Endpoint> source, Optional<Waypoints> through, Optional<Endpoint> sink, Optional<Long> param, boolean returns,
            List<Assume> assuming) implements QueryNode {
        public Flow {
            assuming = List.copyOf(assuming);
            if (returns && (param.isPresent() || sink.isEmpty())) {
                throw new IllegalArgumentException("'return' is a sink's, and never with 'param'");
            }
        }

        /** A flow with no waypoints. */
        public Flow(Expr subject, Optional<Endpoint> source, Optional<Endpoint> sink, Optional<Long> param, boolean returns, List<Assume> assuming) {
            this(subject, source, Optional.empty(), sink, param, returns, assuming);
        }

        /** A flow whose sink, if any, is its methods' parameters. */
        public Flow(Expr subject, Optional<Endpoint> source, Optional<Endpoint> sink, Optional<Long> param, List<Assume> assuming) {
            this(subject, source, sink, param, false, assuming);
        }

        @Override
        public Flow assuming(List<Assume> assumptions) {
            return new Flow(subject, source, through, sink, param, returns, assumptions);
        }
    }

    /**
     * A flow's waypoints as written: one ({@code through e}, named with {@code as n}), several crossed in order (written
     * one after another, or joined by {@code and}), or alternatives ({@code or}) of which a route crosses at least one.
     * {@code and} binds tighter than {@code or}, and parentheses group: {@code through a (through b or through c)}.
     */
    sealed interface Waypoints extends Node permits Waypoint, InOrder, AnyOf {
        /** The waypoints, left to right as written. */
        List<Waypoint> leaves();

        /** The same waypoints, each endpoint replaced by what {@code replace} makes of it. */
        default Waypoints map(java.util.function.Function<Endpoint, Endpoint> replace) {
            return switch (this) {
                case Waypoint waypoint -> new Waypoint(replace.apply(waypoint.endpoint()), waypoint.name());
                case InOrder inOrder -> new InOrder(inOrder.parts().stream().map(part -> part.map(replace)).toList());
                case AnyOf anyOf -> new AnyOf(anyOf.parts().stream().map(part -> part.map(replace)).toList());
            };
        }

        /** These waypoints crossed in order; one stands for itself, and waypoints in order within them are spliced in. */
        static Waypoints inOrder(List<Waypoints> parts) {
            List<Waypoints> flat = new java.util.ArrayList<>();
            parts.forEach(part -> {
                if (part instanceof InOrder inOrder) {
                    flat.addAll(inOrder.parts());
                } else {
                    flat.add(part);
                }
            });
            return flat.size() == 1 ? flat.getFirst() : new InOrder(flat);
        }

        /** At least one of these; one stands for itself, and alternatives within them are spliced in. */
        static Waypoints anyOf(List<Waypoints> parts) {
            List<Waypoints> flat = new java.util.ArrayList<>();
            parts.forEach(part -> {
                if (part instanceof AnyOf anyOf) {
                    flat.addAll(anyOf.parts());
                } else {
                    flat.add(part);
                }
            });
            return flat.size() == 1 ? flat.getFirst() : new AnyOf(flat);
        }
    }

    /** {@code through e [as n]}: a call the value crosses, named {@code n} beside the flow's variable when bound. */
    record Waypoint(Endpoint endpoint, Optional<String> name) implements Waypoints {
        @Override
        public List<Waypoint> leaves() {
            return List.of(this);
        }
    }

    /** Waypoints crossed in order: {@code through a through b}, or {@code through a and through b}. */
    record InOrder(List<Waypoints> parts) implements Waypoints {
        public InOrder {
            parts = List.copyOf(parts);
            if (parts.size() < 2) {
                throw new IllegalArgumentException("Waypoints in order are two or more");
            }
        }

        @Override
        public List<Waypoint> leaves() {
            return parts.stream().flatMap(part -> part.leaves().stream()).toList();
        }
    }

    /** {@code through a or through b}: a route crosses at least one; those it crosses are bound. */
    record AnyOf(List<Waypoints> parts) implements Waypoints {
        public AnyOf {
            parts = List.copyOf(parts);
            if (parts.size() < 2) {
                throw new IllegalArgumentException("Alternative waypoints are two or more");
            }
        }

        @Override
        public List<Waypoint> leaves() {
            return parts.stream().flatMap(part -> part.leaves().stream()).toList();
        }
    }

    /** The bindings and the filter shared by {@code from} and {@code exists}. */
    record From(List<Binding> bindings, Optional<Expr> where) implements Node {
        public From {
            bindings = List.copyOf(bindings);
        }
    }

    /**
     * {@code source name}: {@code bean b}, {@code annotatedWith(@RestController) c}, {@code (from ...) f},
     * {@code m.annotation a}, {@code m.tags* t}.
     */
    record Binding(String name, Source source) implements Node {
    }

    /** What a binding ranges over: a relation, a call, a subquery, a navigation or a spread. */
    sealed interface Source extends Node permits Relation, Invoke, Subquery, Navigate, Expr.Spread {
    }

    /**
     * {@code m.annotation}: the rows of a multi-valued attribute of an earlier variable's value ({@code target},
     * a variable and any single-valued attributes read from it: {@code b.class.annotation}).
     */
    record Navigate(Expr target, String attribute) implements Source {
    }

    /**
     * What a flow starts at, passes through or ends at: a method reference ({@code A#x(..)}), a definition call
     * returning methods (or parameters, or call sites), or a subquery selecting them.
     */
    sealed interface Endpoint extends Node permits Expr.MethodRef, Invoke, Subquery {
    }

    /** A fact relation, by name: {@code bean}. */
    record Relation(String name) implements Source {
    }

    /** A definition or function that returns rows: {@code annotatedWith(@RestController)}. */
    record Invoke(String function, List<Expr> args) implements Source, Endpoint {
        public Invoke {
            args = List.copyOf(args);
        }
    }

    /** {@code (from ... select x)}: a query in parentheses, whose rows a binding or a flow's endpoint reads. */
    record Subquery(QueryNode query) implements Source, Endpoint {
    }

    /** An assumption as written: {@code profiles("prod")} or {@code config closed}. */
    sealed interface Assume extends Node permits AssumeCall, ConfigClosed {
    }

    /** {@code name(args)}: {@code profiles("prod")}, {@code version("spring-boot", "3.2.0")}. */
    record AssumeCall(String name, List<Expr> args) implements Assume {
        public AssumeCall {
            args = List.copyOf(args);
        }
    }

    /** {@code config closed}: nothing outside the scanned configuration files sets or overrides a property. */
    record ConfigClosed() implements Assume {
    }
}
