package dev.crain.bjteprobe.code.annotations;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;

/** Something annotations are written on. */
public sealed interface Annotated permits Annotated.OnType, Annotated.OnMethod, Annotated.OnField, Annotated.OnParameter {
    String render();

    /** Annotations on a class, interface, enum, record or annotation type. */
    record OnType(TypeName type) implements Annotated {
        @Override
        public String render() {
            return type.binaryName();
        }
    }

    /** Annotations on a method or constructor. */
    record OnMethod(MethodRef method) implements Annotated {
        @Override
        public String render() {
            return method.render();
        }
    }

    /** Annotations on the field {@code name} that {@code owner} declares. */
    record OnField(TypeName owner, String name) implements Annotated {
        @Override
        public String render() {
            return owner.binaryName() + "#" + name;
        }
    }

    /** Annotations on a method's parameter, by its position in the descriptor from 0. */
    record OnParameter(MethodRef method, int index) implements Annotated {
        @Override
        public String render() {
            return method.render() + " parameter " + index;
        }
    }
}
