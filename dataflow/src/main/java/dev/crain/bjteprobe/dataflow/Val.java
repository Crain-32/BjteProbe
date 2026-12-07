package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.FieldRef;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * An abstract value: what the analysis knows a variable holds. Values are immutable and compare by their rendered
 * text, so sets of them are deterministic. Every value can say which {@link Source}s fed it, and approximations
 * ({@link OneOf} over its cap, {@link Opaque}, {@link Cut}) keep those sources.
 */
public sealed interface Val extends Comparable<Val> {
    String render();

    /** The parameters, fields, calls and allocations this value was computed from. */
    SortedSet<Source> sources();

    /** Nesting depth; values deeper than {@link Dataflow#MAX_DEPTH} are {@link Cut}. */
    int depth();

    @Override
    default int compareTo(Val other) {
        int byText = render().compareTo(other.render());
        return byText != 0 ? byText : toString().compareTo(other.toString());
    }

    /** A literal: String, Integer, Long, Float, Double, or null. */
    record Const(Object value, JvmType type) implements Val {
        public static Const of(String text) {
            return new Const(text, JvmType.of(TypeName.of("java.lang.String")));
        }

        public static Const of(int number) {
            return new Const(number, JvmType.INT);
        }

        @Override
        public String render() {
            return switch (value) {
                case null -> "null";
                case String text -> '"' + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + '"';
                case Long number -> number + "L";
                case Float number -> number + "f";
                default -> value.toString();
            };
        }

        @Override
        public SortedSet<Source> sources() {
            return Collections.emptySortedSet();
        }

        @Override
        public int depth() {
            return 1;
        }
    }

    /** A class literal ({@code Foo.class}), of {@code type}. */
    record ClassLit(JvmType type) implements Val {
        @Override
        public String render() {
            return simple(type) + ".class";
        }

        @Override
        public SortedSet<Source> sources() {
            return Collections.emptySortedSet();
        }

        @Override
        public int depth() {
            return 1;
        }
    }

    /**
     * The method's parameter {@code index} (from 0, not counting {@code this}), with its name where the class file
     * keeps it.
     */
    record Param(int index, Optional<String> name) implements Val {
        @Override
        public String render() {
            return new Source.Param(index, name).render();
        }

        @Override
        public SortedSet<Source> sources() {
            return set(new Source.Param(index, name));
        }

        @Override
        public int depth() {
            return 1;
        }
    }

    /** The method's receiver, {@code this}. */
    record This() implements Val {
        @Override
        public String render() {
            return "this";
        }

        @Override
        public SortedSet<Source> sources() {
            return set(new Source.This());
        }

        @Override
        public int depth() {
            return 1;
        }
    }

    /** The value of a static field at the time it was read. */
    record Static(FieldRef field) implements Val {
        @Override
        public String render() {
            return new Source.Static(field).render();
        }

        @Override
        public SortedSet<Source> sources() {
            return set(new Source.Static(field));
        }

        @Override
        public int depth() {
            return 1;
        }
    }

    /** {@code base.field}, read at some point; what was stored there isn't known in this method. */
    record Field(Val base, FieldRef field) implements Val {
        @Override
        public String render() {
            return base.render() + "." + field.name();
        }

        @Override
        public SortedSet<Source> sources() {
            return path(this).map(Val::set).orElseGet(base::sources);
        }

        @Override
        public int depth() {
            return base.depth() + 1;
        }
    }

    /** An object allocated here, with its constructor arguments. */
    record Obj(TypeName type, MethodKey constructor, List<Val> args, Site site) implements Val {
        public Obj {
            args = List.copyOf(args);
        }

        @Override
        public String render() {
            if (view()) {
                return args.getFirst().render() + "." + constructor.name() + "()";
            }
            return "new " + type.simpleName() + list(args);
        }

        /**
         * Whether a model made it as a view of the one value it was made with: a map's {@code values()},
         * {@code keySet()}, {@code entrySet()} and their entries, a collection's {@code iterator()}. Its constructor is
         * named by the call that made it, and it renders as that call: {@code p0(chains).iterator()}.
         */
        public boolean view() {
            return !constructor.name().startsWith("<") && args.size() == 1;
        }

        @Override
        public SortedSet<Source> sources() {
            return union(set(new Source.Alloc(type, site)), args);
        }

        @Override
        public int depth() {
            return 1 + maxDepth(args);
        }
    }

    /** An array allocated here, with what was stored at each constant index ({@code anyIndex}: at others). */
    record ArrayOf(JvmType component, Site site, SortedMap<Integer, Val> elements, Optional<Val> anyIndex) implements Val {
        public ArrayOf {
            elements = Collections.unmodifiableSortedMap(new TreeMap<>(elements));
        }

        @Override
        public String render() {
            String known = elements.entrySet().stream().map(entry -> entry.getKey() + ": " + entry.getValue().render())
                    .collect(Collectors.joining(", "));
            return simple(component) + "[]{" + known + anyIndex.map(any -> (known.isEmpty() ? "" : ", ") + "*: " + any.render()).orElse("")
                    + "}";
        }

        @Override
        public SortedSet<Source> sources() {
            SortedSet<Source> all = union(set(new Source.Alloc(TypeName.of("java.lang.Object"), site)), elements.values());
            anyIndex.ifPresent(any -> all.addAll(any.sources()));
            return all;
        }

        @Override
        public int depth() {
            return 1 + Math.max(maxDepth(elements.values()), anyIndex.map(Val::depth).orElse(0));
        }
    }

    /**
     * A call's result nothing answered. {@code through}: for a call a flow keeps visible (its source), the calls its
     * result was returned across on the way here, nearest the call first, each once: the route a flow reports. Not
     * rendered.
     */
    record Call(MethodRef method, Optional<Val> receiver, List<Val> args, Site site, List<Site> through) implements Val {
        public Call {
            args = List.copyOf(args);
            through = List.copyOf(through);
        }

        public Call(MethodRef method, Optional<Val> receiver, List<Val> args, Site site) {
            this(method, receiver, args, site, List.of());
        }

        @Override
        public String render() {
            return receiver.map(value -> value.render() + ".").orElse("") + method.owner().simpleName() + "#" + method.name() + list(args);
        }

        @Override
        public SortedSet<Source> sources() {
            SortedSet<Source> all = union(set(new Source.Result(method, site, through)), args);
            receiver.ifPresent(value -> all.addAll(value.sources()));
            return all;
        }

        @Override
        public int depth() {
            return 1 + Math.max(maxDepth(args), receiver.map(Val::depth).orElse(0));
        }
    }

    /** A lambda or method reference: {@code iface.method} implemented by {@code impl}, with captured values. */
    record Fn(TypeName iface, String method, MethodRef impl, dev.crain.bjteprobe.code.ir.Expr.RefKind kind, List<Val> captured)
            implements Val {
        public Fn {
            captured = List.copyOf(captured);
        }

        @Override
        public String render() {
            return "fn " + impl.owner().simpleName() + "#" + impl.name() + (captured.isEmpty() ? "" : list(captured));
        }

        @Override
        public SortedSet<Source> sources() {
            return union(new TreeSet<>(), captured);
        }

        @Override
        public int depth() {
            return 1 + maxDepth(captured);
        }
    }

    /** String concatenation with at least one part that isn't constant. */
    record Concat(List<Part> parts) implements Val {
        public Concat {
            parts = List.copyOf(parts);
        }

        /** One part of a concatenation, in order: constant text or a value. */
        public sealed interface Part permits Text, Value {
        }

        /** Constant text. */
        public record Text(String text) implements Part {
        }

        /** A value's text; the analysis folds a constant into {@link Text} instead. */
        public record Value(Val value) implements Part {
        }

        @Override
        public String render() {
            return "concat(" + parts.stream().map(part -> switch (part) {
                case Text text -> Const.of(text.text()).render();
                case Value value -> value.value().render();
            }).collect(Collectors.joining(", ")) + ")";
        }

        @Override
        public SortedSet<Source> sources() {
            return union(new TreeSet<>(), parts.stream().filter(Value.class::isInstance).map(part -> ((Value) part).value()).toList());
        }

        @Override
        public int depth() {
            return 1 + maxDepth(parts.stream().filter(Value.class::isInstance).map(part -> ((Value) part).value()).toList());
        }
    }

    /**
     * A collection, map, Optional, stream or reactive publisher whose contents are {@code element} (and, for maps,
     * keys {@code key}); an empty element means none are known to be in it.
     */
    record Container(TypeName kind, Optional<Val> key, Optional<Val> element) implements Val {
        @Override
        public String render() {
            return kind.simpleName() + "{" + key.map(value -> value.render() + " -> ").orElse("") + element.map(Val::render).orElse("") + "}";
        }

        @Override
        public SortedSet<Source> sources() {
            SortedSet<Source> all = new TreeSet<>();
            key.ifPresent(value -> all.addAll(value.sources()));
            element.ifPresent(value -> all.addAll(value.sources()));
            return all;
        }

        @Override
        public int depth() {
            return 1 + Math.max(key.map(Val::depth).orElse(0), element.map(Val::depth).orElse(0));
        }
    }

    /** One of a few alternatives (2 to {@link Dataflow#MAX_OPTIONS}), from different paths. */
    record OneOf(SortedSet<Val> options) implements Val {
        public OneOf {
            options = Collections.unmodifiableSortedSet(new TreeSet<>(options));
        }

        @Override
        public String render() {
            return "oneof(" + options.stream().map(Val::render).collect(Collectors.joining(" | ")) + ")";
        }

        @Override
        public SortedSet<Source> sources() {
            return union(new TreeSet<>(), options);
        }

        @Override
        public int depth() {
            return 1 + maxDepth(options);
        }
    }

    /**
     * A value a domain models itself ({@link DomainValue}): dataflow carries it, merges two where paths meet when the
     * domain can ({@link DomainValue#merge}) and substitutes the values it holds ({@link DomainValue#substitute}), but
     * never reads it.
     */
    record Domain(DomainValue value) implements Val {
        @Override
        public String render() {
            return value.render();
        }

        @Override
        public SortedSet<Source> sources() {
            return value.sources();
        }

        @Override
        public int depth() {
            return value.depth();
        }
    }

    /** Not modelled ({@code why} says how it arose), but computed from {@code sources}. */
    record Opaque(String why, SortedSet<Source> sources) implements Val {
        public Opaque {
            sources = Collections.unmodifiableSortedSet(new TreeSet<>(sources));
        }

        @Override
        public String render() {
            return "opaque(" + why + ")" + renderSources(sources);
        }

        @Override
        public int depth() {
            return 1;
        }
    }

    /**
     * A value the analysis stopped following ({@code reason}: {@code depth}, for a part nested deeper than
     * {@link Dataflow#MAX_DEPTH}, or cut to keep a value within {@link Dataflow#MAX_SIZE} parts), computed from
     * {@code sources}. Never empty-handed: the sources are what was known where it stopped.
     */
    record Cut(String reason, SortedSet<Source> sources) implements Val {
        public Cut {
            sources = Collections.unmodifiableSortedSet(new TreeSet<>(sources));
        }

        @Override
        public String render() {
            return "cut(" + reason + ")" + renderSources(sources);
        }

        @Override
        public int depth() {
            return 1;
        }
    }

    /** The source a value is when it is itself a field path or a path root. */
    static Optional<Source> path(Val value) {
        return switch (value) {
            case Param param -> Optional.of(new Source.Param(param.index(), param.name()));
            case This ignored -> Optional.of(new Source.This());
            case Static field -> Optional.of(new Source.Static(field.field()));
            case Call call -> Optional.of(new Source.Result(call.method(), call.site(), call.through()));
            case Obj obj -> Optional.of(new Source.Alloc(obj.type(), obj.site()));
            case Field field -> path(field.base()).map(base -> switch (base) {
                case Source.Path existing -> existing.fields().size() >= Source.MAX_PATH
                        ? new Source.Path(existing.root(), existing.fields(), true)
                        : new Source.Path(existing.root(), append(existing.fields(), field.field()), existing.cut());
                default -> new Source.Path(base, List.of(field.field()), false);
            });
            default -> Optional.empty();
        };
    }

    private static List<FieldRef> append(List<FieldRef> list, FieldRef item) {
        List<FieldRef> longer = new java.util.ArrayList<>(list);
        longer.add(item);
        return longer;
    }

    private static SortedSet<Source> set(Source source) {
        TreeSet<Source> set = new TreeSet<>();
        set.add(source);
        return set;
    }

    private static SortedSet<Source> union(SortedSet<Source> into, java.util.Collection<Val> values) {
        values.forEach(value -> into.addAll(value.sources()));
        return into;
    }

    private static int maxDepth(java.util.Collection<Val> values) {
        return values.stream().mapToInt(Val::depth).max().orElse(0);
    }

    private static String list(List<Val> values) {
        return values.stream().map(Val::render).collect(Collectors.joining(", ", "(", ")"));
    }

    private static String renderSources(SortedSet<Source> sources) {
        return sources.stream().map(Source::render).collect(Collectors.joining(", ", "{", "}"));
    }

    private static String simple(JvmType type) {
        return switch (type) {
            case JvmType.Reference reference -> reference.name().simpleName();
            case JvmType.Array array -> simple(array.component()) + "[]";
            case JvmType.Primitive primitive -> primitive.render();
        };
    }
}
