package dev.crain.bjteprobe.code.annotations;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;

/** Something annotations are written on. */
public sealed interface Annotated permits Annotated.OnType, Annotated.OnMethod, Annotated.OnField, Annotated.OnParameter {
    String render();

    record OnType(TypeName type) implements Annotated {
        @Override
        public String render() {
            return type.binaryName();
        }
    }

    record OnMethod(MethodRef method) implements Annotated {
        @Override
        public String render() {
            return method.render();
        }
    }

    record OnField(TypeName owner, String name) implements Annotated {
        @Override
        public String render() {
            return owner.binaryName() + "#" + name;
        }
    }

    record OnParameter(MethodRef method, int index) implements Annotated {
        @Override
        public String render() {
            return method.render() + " parameter " + index;
        }
    }
}
