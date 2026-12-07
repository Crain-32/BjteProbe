package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.FieldRef;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Where part of a value came from: a parameter, a field path, a call's result, an allocation. A value's sources
 * survive every approximation (widening, too many alternatives, depth limits), so even an {@link Val.Opaque} value
 * still says which inputs fed it. That is what telling which inputs feed a field is built on.
 */
public sealed interface Source extends Comparable<Source> {
    /** Field paths longer than this are cut, so the set of sources a method can produce stays finite. */
    int MAX_PATH = 4;

    String render();

    @Override
    default int compareTo(Source other) {
        int byText = render().compareTo(other.render());
        return byText != 0 ? byText : toString().compareTo(other.toString());
    }

    /** The method's parameter {@code index} (from 0, not counting {@code this}), named where the class file says. */
    record Param(int index, Optional<String> name) implements Source {
        @Override
        public String render() {
            return "p" + index + name.map(text -> "(" + text + ")").orElse("");
        }
    }

    /** The method's receiver, {@code this}. */
    record This() implements Source {
        @Override
        public String render() {
            return "this";
        }
    }

    /** A static field's value. */
    record Static(FieldRef field) implements Source {
        @Override
        public String render() {
            return field.owner().simpleName() + "." + field.name();
        }
    }

    /** A call's result; {@code through} as {@link Val.Call#through}: the calls it was returned across, not rendered. */
    record Result(MethodRef method, Site site, List<Site> through) implements Source {
        public Result {
            through = List.copyOf(through);
        }

        public Result(MethodRef method, Site site) {
            this(method, site, List.of());
        }

        @Override
        public String render() {
            return method.owner().simpleName() + "#" + method.name() + "()@" + site.render();
        }
    }

    /** An object or array allocated at {@code site} ({@code type} is {@code Object} for an array). */
    record Alloc(TypeName type, Site site) implements Source {
        @Override
        public String render() {
            return "new " + type.simpleName() + "@" + site.render();
        }
    }

    /** An exception caught by the handler at {@code site}. */
    record Caught(Site site) implements Source {
        @Override
        public String render() {
            return "caught@" + site.render();
        }
    }

    /**
     * {@code root.f.g}: a field read through a chain of fields, rooted at a source that isn't itself a path. A path
     * longer than {@link #MAX_PATH} is kept to that length and marked {@code cut}, so it never passes for a root. The
     * fields keep their owners, so a flow can tell {@code PayEntry.salary} from {@code LedgerRecord.salary}.
     */
    record Path(Source root, List<FieldRef> fields, boolean cut) implements Source {
        public Path {
            if (root instanceof Path) {
                throw new IllegalArgumentException("Path roots are never paths: " + root);
            }
            fields = List.copyOf(fields);
        }

        @Override
        public String render() {
            return root.render() + "." + fields.stream().map(FieldRef::name).collect(Collectors.joining(".")) + (cut ? ".(cut)" : "");
        }
    }
}
