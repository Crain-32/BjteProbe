package dev.crain.bjteprobe.code.calls;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.core.Location;

/**
 * A field read or written in a method's code ({@code f.reads a}, {@code f.writes a}): {@code getfield} and
 * {@code getstatic}, {@code putfield} and {@code putstatic}.
 *
 * @param method   the method whose code reads or writes it
 * @param index    its place among {@code method}'s field accesses, in bytecode order from 0
 * @param kind     a read or a write
 * @param field    the field as the instruction names it: its owner is the class the code wrote ({@code sub.x} names
 *                 {@code Sub#x} though {@code x} is declared in {@code Sub}'s superclass)
 * @param location the instruction: {@code method}, its line and bytecode offset
 */
public record FieldAccess(MethodRef method, int index, AccessKind kind, FieldRef field, Location location) {

    /** Whether a field access reads or writes. */
    public enum AccessKind { READ, WRITE }

    /** {@code fixture.notify.Alerts#alert(Ljava/lang/String;)Ljava/lang/String;:14@1 reads fixture.notify.Alerts#notifier}. */
    public String render() {
        return location.render() + (kind == AccessKind.READ ? " reads " : " writes ") + field.render();
    }

    @Override
    public String toString() {
        return render();
    }
}
