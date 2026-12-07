package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.query.dsl.Term;
import java.util.List;
import java.util.function.BiFunction;

/**
 * A one-argument Java function, and its typed handle for the Java DSL. A call writes the function's name, qualified
 * by its domain where another domain registers the same name ({@link Schema#written}).
 */
public final class Fn1<A, R> {
    private final FunctionDef def;
    private final QType<R> result;

    private Fn1(FunctionDef def, QType<R> result) {
        this.def = def;
        this.result = result;
    }

    public static <A, R> Fn1<A, R> of(String name, QType<R> result, String param, QType<A> type,
            BiFunction<A, FunctionContext, Fact<R>> body) {
        return new Fn1<>(new FunctionDef(name, List.of(new FunctionDef.ParamDef(param, type)), result,
                (args, origins, context) -> body.apply(type.javaType().cast(args.getFirst()), context)), result);
    }

    /** A body that also sees where its argument was read ({@link Attr#origin}), to cite it in evidence. */
    @FunctionalInterface
    public interface Located<A, R> {
        Fact<R> apply(A arg, Location origin, FunctionContext context);
    }

    /**
     * As {@link #of}, for a function whose evidence cites where its argument was read: {@code resolve(i.value)}
     * cites the {@code @Value} the text came from, {@code resolve("${a}")} nothing.
     */
    public static <A, R> Fn1<A, R> located(String name, QType<R> result, String param, QType<A> type, Located<A, R> body) {
        return new Fn1<>(new FunctionDef(name, List.of(new FunctionDef.ParamDef(param, type)), result,
                (args, origins, context) -> body.apply(type.javaType().cast(args.getFirst()), origins.getFirst(), context)), result);
    }

    public FunctionDef def() {
        return def;
    }

    /**
     * This function, its body for {@code versions} of a library only ({@link FunctionDef#covers}): on a scan with the
     * library at a version none covers, a call is undetermined and says so ({@code NO_BODY}); without the library, it
     * has no value. Call it where the constant is declared, before the function is registered.
     */
    public Fn1<A, R> covering(Applicability.InRange... versions) {
        return new Fn1<>(def.covering(List.of(versions)), result);
    }

    /** A call; the argument may be of any type the parameter accepts (a member of a union, say). */
    public Term<R> call(Term<? extends A> arg) {
        return Term.call(Schema.installed().written(def), result, List.of(arg));
    }

    /**
     * {@code !name(arg)}: a call whose "no value" is UNKNOWN, so the row stays, where {@link #call} drops it. The
     * text's {@code !} is a method of the function's handle, so only a function call can have it.
     */
    public Term<R> callOrUnknown(Term<? extends A> arg) {
        return Term.callOrUnknown(Schema.installed().written(def), result, List.of(arg));
    }
}
