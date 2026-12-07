package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.query.dsl.Term;
import java.util.List;

/** A two-argument Java function, and its typed handle for the Java DSL. */
public final class Fn2<A, B, R> {
    private final FunctionDef def;
    private final QType<R> result;

    /** The function's Java body: its value for two arguments, as a fact ({@link FunctionDef}). */
    @FunctionalInterface
    public interface Body<A, B, R> {
        Fact<R> apply(A first, B second, FunctionContext context);
    }

    private Fn2(FunctionDef def, QType<R> result) {
        this.def = def;
        this.result = result;
    }

    public static <A, B, R> Fn2<A, B, R> of(String name, QType<R> result, String first, QType<A> firstType, String second,
            QType<B> secondType, Body<A, B, R> body) {
        return new Fn2<>(new FunctionDef(name,
                List.of(new FunctionDef.ParamDef(first, firstType), new FunctionDef.ParamDef(second, secondType)), result,
                (args, origins, context) -> body.apply(firstType.javaType().cast(args.get(0)), secondType.javaType().cast(args.get(1)),
                        context)),
                result);
    }

    /**
     * This function with a coarse key per argument, for joins: {@code MATCHES.keyed(pattern -> firstSegment(pattern),
     * path -> firstSegment(path))}. A where clause whose conjunct calls it on two bindings' values
     * ({@code matches(r.pattern, f.path)}) is evaluated only for pairs whose buckets match, or where either is
     * {@link CoarseKey#ANY}: the evaluator buckets the later binding's rows once and looks up the earlier one's bucket.
     *
     * <p>The function must be a {@code Bool} one that is FALSE for two values whose buckets differ (neither ANY), with
     * nothing a query needs from that FALSE: no evidence or assumption, and no setting it read only to say so. The
     * answer is then the same as without keys; only the number of calls changes. The keys are on the handle, each a
     * function of one argument's value.
     */
    @SuppressWarnings("unchecked")
    public Fn2<A, B, R> keyed(CoarseKey<? super A> first, CoarseKey<? super B> second) {
        if (result != Prim.BOOL) {
            throw new IllegalArgumentException(def.name() + " returns " + result.name() + "; coarse keys are for a Bool function");
        }
        QType<?> firstType = def.params().get(0).type();
        QType<?> secondType = def.params().get(1).type();
        CoarseKey<Object> one = value -> ((CoarseKey<Object>) first).bucket(firstType.javaType().cast(value));
        CoarseKey<Object> two = value -> ((CoarseKey<Object>) second).bucket(secondType.javaType().cast(value));
        return new Fn2<>(def.keyed(List.of(one, two)), result);
    }

    public FunctionDef def() {
        return def;
    }

    /**
     * This function, its body for {@code versions} of a library only ({@link FunctionDef#covers}): on a scan with the
     * library at a version none covers, a call is undetermined and says so ({@code NO_BODY}); without the library, it
     * has no value. Call it where the constant is declared, before the function is registered.
     */
    public Fn2<A, B, R> covering(Applicability.InRange... versions) {
        return new Fn2<>(def.covering(List.of(versions)), result);
    }

    public Term<R> call(Term<? extends A> first, Term<? extends B> second) {
        return Term.call(Schema.installed().written(def), result, List.of(first, second));
    }

    /** {@code !name(first, second)}: a call whose "no value" is UNKNOWN, as {@link Fn1#callOrUnknown}. */
    public Term<R> callOrUnknown(Term<? extends A> first, Term<? extends B> second) {
        return Term.callOrUnknown(Schema.installed().written(def), result, List.of(first, second));
    }
}
