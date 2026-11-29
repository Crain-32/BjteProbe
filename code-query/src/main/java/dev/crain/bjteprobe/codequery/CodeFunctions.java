package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.Fn2;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.Matcher;
import dev.crain.bjteprobe.query.schema.MemberRef;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.UnionType;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The code built-in's functions: {@code reaches(a, b)}, whether method {@code a}'s code may reach {@code b} through
 * calls. Plain Java; a domain in scope that knows how calls are dispatched says so through
 * {@link DispatchContributor}.
 */
public final class CodeFunctions {
    /** What {@code reaches}' second argument may be: a bound method, or a method reference ({@code A#x(..)}). */
    @SuppressWarnings("unchecked")
    public static final QType<Object> METHOD_OR_REF = (QType<Object>) UnionType.of(CodeTypes.METHOD, Builtins.METHOD_REF);

    /**
     * {@code reaches(a, b)}: whether a path of one or more calls leads from method {@code a}'s code to a method
     * {@code b} matches, as {@code c.target == b} matches a call's target (the method on {@code b}'s class or a
     * subtype; any overload for {@code (..)}). TRUE where a path of TRUE steps leads there, with the shortest such
     * path as evidence and the labels and assumptions of its steps; UNKNOWN where only paths with an UNKNOWN step do,
     * with one and the step, or where the walk can't rule {@code b} out (code it can't read, a call whose dispatch gave
     * up); FALSE only where the walk from {@code a} completed without reaching {@code b}. Library methods are ends: a
     * path reaches one where application code on it calls it. {@code reaches(m, m)} is TRUE only through a cycle.
     *
     * <p>Outside every domain the calls are dispatched by the class hierarchy ({@link CallGraph}); under a domain
     * that contributes a {@link DispatchContributor} (the spring domain's {@code targets(c)}), by that domain. What
     * {@code a} reaches is walked once per scan, start, and dispatch in scope with what it reads
     * ({@link DispatchContributor#key}), and each {@code b} tested against it, so a join over {@code b} doesn't walk
     * again.
     */
    public static final Fn2<MethodRef, Object, Tri> REACHES = Fn2.of("reaches", Prim.BOOL, "from", CodeTypes.METHOD, "to", METHOD_OR_REF,
            CodeFunctions::reaches);

    private static final Object MEMO = new Object();

    private CodeFunctions() {
    }

    private static Fact<Tri> reaches(MethodRef from, Object to, FunctionContext context) {
        Optional<CodeIndex> index = context.scan().facet(CodeIndex.class);
        if (index.isEmpty()) {
            return Fact.<Tri>of(Tri.UNKNOWN).because(new Evidence("the scan has no code index to read calls from", Location.NOWHERE)).partial();
        }
        String b = to instanceof MemberRef.Method ref ? written(ref, context) : CodeTypes.render((MethodRef) to);
        if (index.get().origin(from.owner()) != Origin.APPLICATION) {
            return Fact.of(Tri.UNKNOWN).because(new Evidence(CodeTypes.render(from) + " is "
                    + (index.get().type(from.owner()).isEmpty() ? "in a class the scan can't read" : "a library's method") + ": reaches reads "
                    + "the application's code only, so whether it reaches " + b + " isn't known", Location.member(from.owner().binaryName(),
                    from.key().render()))).partial();
        }
        Reachability.Reach reach = reach(from, context, index.get());
        return switch (to) {
            case MemberRef.Method ref -> reach.answer(ref.name(),
                    method -> method.name().equals(ref.name()) && CodeMatchers.parametersMatch(ref.params(), method.descriptor())
                            ? CodeMatchers.type(method.owner(), ref.owner(), Matcher.Reach.BRANCH, context) : Fact.of(Tri.FALSE),
                    end -> CodeMatchers.parametersMatch(ref.params(), end.descriptor()) ? subtypeOf(context.scan().vocabulary().resolve(ref.owner())
                            .names().stream().map(TypeName::of).toList(), end.owner(), index.get()) : Tri.FALSE, b);
            case MethodRef method -> reach.answer(method.name(),
                    candidate -> candidate.key().equals(method.key()) ? owned(candidate.owner(), method.owner(), index.get()) : Fact.of(Tri.FALSE),
                    end -> end.key().equals(method.key()) ? subtypeOf(List.of(method.owner()), end.owner(), index.get()) : Tri.FALSE, b);
            default -> throw new IllegalArgumentException("reaches' second argument is a Method or a method reference, not " + to);
        };
    }

    /** A method reference as evidence names it: its class by binary name where the scan resolves it to one. */
    private static String written(MemberRef.Method ref, FunctionContext context) {
        java.util.Set<String> names = context.scan().vocabulary().resolve(ref.owner()).names();
        String owner = names.size() == 1 ? names.iterator().next() : ref.owner().id();
        return owner + "#" + (ref.name().equals(MemberRef.CONSTRUCTOR) ? "new" : ref.name())
                + ref.params().map(list -> "(" + String.join(", ", list) + ")").orElse("(..)");
    }

    /** {@code from}'s reach under the dispatches in scope, walked once per scan, start and what the dispatches read. */
    static Reachability.Reach reach(MethodRef from, FunctionContext context, CodeIndex index) {
        List<DispatchContributor> dispatches = DispatchContributor.active(context.domains());
        List<Object> key = new ArrayList<>();
        key.add(MEMO);
        key.add(from);
        for (DispatchContributor dispatch : dispatches) {
            key.add(dispatch);
            key.add(dispatch.key(context));
        }
        return context.memo(List.copyOf(key), () -> Reachability.walk(from, new CallGraph(context, dispatches, index)));
    }

    /** Whether a method of {@code type} is one of {@code owner}'s: the same class, or a subtype. */
    private static Fact<Tri> owned(TypeName type, TypeName owner, CodeIndex index) {
        if (type.equals(owner)) {
            return Fact.of(Tri.TRUE);
        }
        Tri subtype = index.hierarchy().isSubtype(type, owner);
        return subtype == Tri.UNKNOWN ? Fact.of(Tri.UNKNOWN).because(new Evidence("some supertypes of " + type + " are not on the classpath",
                Location.type(type.binaryName()))) : Fact.of(subtype);
    }

    /**
     * Whether one of {@code types}, a library's, is a proper subtype of {@code called}, so a virtual call naming
     * {@code called}'s method may run its: an application class's method that may run there, the dispatch lists.
     */
    private static Tri subtypeOf(List<TypeName> types, TypeName called, CodeIndex index) {
        Tri any = Tri.FALSE;
        for (TypeName type : types) {
            if (!type.equals(called) && index.origin(type) != Origin.APPLICATION) {
                any = any.or(index.hierarchy().isSubtype(type, called));
            }
        }
        return any;
    }
}
