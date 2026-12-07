package dev.crain.bjteprobe.code.calls;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Rendering;
import java.util.Optional;

/**
 * A call in a method's code, as the class file writes it ({@code m.calls c}, {@code m.callers c}): the method the
 * instruction names, not the one that runs, which the class hierarchy and the objects at run time decide. Pure Java:
 * nothing here knows a library.
 *
 * @param method   the method whose code makes the call
 * @param index    on a call site the code built-in lists ({@code m.calls}, {@code m.callers}, the call graph): its
 *                 place among {@code method}'s calls, in bytecode order from 0. A call site a domain makes itself
 *                 holds something else here: the instruction's bytecode offset (one made for a call the dataflow
 *                 reached), or -1 (one made for a place where the built-in lists no call, such as a call the IR
 *                 makes of a normalised form). So it is a position only on the built-in's call sites; elsewhere the
 *                 same number may be another call's position
 * @param kind     how it calls
 * @param target   the method the instruction names ({@code A#x(..)} for {@code a.x()} with {@code a} declared as an
 *                 {@code A}); a constructor for {@link CallKind#NEW}; the implementation for a lambda or method
 *                 reference
 * @param receiver what the call is made on
 * @param field    for a {@link Receiver#FIELD} receiver, the field it was read from, as the instruction names it
 * @param param    for a {@link Receiver#PARAM} receiver, the parameter's position in the descriptor from 0
 *                 ({@code this} isn't one), as code-query's {@code Parameter.index} counts it; else -1
 * @param location the instruction: {@code method}, its line and bytecode offset
 */
public record CallSite(MethodRef method, int index, CallKind kind, MethodRef target, Receiver receiver, Optional<FieldRef> field,
        int param, Location location) {

    /** How a call site calls its target. */
    public enum CallKind {
        /** {@code invokevirtual}. */
        VIRTUAL,
        /** {@code invokeinterface}. */
        INTERFACE,
        /** {@code invokespecial}: {@code super.x()}, a private method in old class files, {@code super(..)} and {@code this(..)}. */
        SPECIAL,
        /** {@code invokestatic}. */
        STATIC,
        /** {@code new T(..)}: the object made and its constructor called; the target is the constructor. */
        NEW,
        /**
         * A lambda: the {@code invokedynamic} that makes the function object, whose target is the method javac wrote
         * for the lambda's body (synthetic, in the same class). The body runs when the object is called, not here.
         */
        LAMBDA,
        /** A method reference ({@code Foo::bar}, {@code Foo::new}): as a lambda, its target the method referred to. */
        REFERENCE
    }

    /** What a call is made on, followed through casts and through phis whose inputs all agree. */
    public enum Receiver {
        /** The method's own object: {@code this.x()}, {@code x()}, {@code super.x()}, {@code super(..)}. */
        THIS,
        /** A value read from a field, an instance field or a static one: {@code this.items.add(..)}. */
        FIELD,
        /** One of the method's parameters (not {@code this}). */
        PARAM,
        /** An object the method makes with {@code new}, and a {@code new}'s constructor call itself. */
        NEW,
        /** What another call returned: a builder chain's {@code sb.append(..).toString()}. */
        RESULT,
        /** Any other value: a local whose definitions disagree, an array's element, a constant, a caught exception. */
        LOCAL,
        /**
         * None: a static call, and a lambda or method reference that binds no receiver (a static method, a
         * constructor, {@code String::length}, a lambda that doesn't capture {@code this}).
         */
        STATIC
    }

    public CallSite {
        if (param < -1) {
            throw new IllegalArgumentException("A call site's parameter index is -1 or more: " + param);
        }
    }

    /** {@code fixture.notify.Alerts#alert(Ljava/lang/String;)Ljava/lang/String;:14@5 -> fixture.notify.Notifier#send(java.lang.String)}. */
    public String render() {
        return location.render() + " -> " + Calls.render(target);
    }

    /** As {@code rendering} shows it: {@code f.n.Alerts#alert:14 -> f.n.Notifier#send(String)} where it is short. */
    public String render(Rendering rendering) {
        return rendering.full() ? render() : location.render(rendering) + " -> " + Calls.render(target, rendering);
    }

    @Override
    public String toString() {
        return render();
    }
}
