package dev.crain.bjteprobe.core;

/**
 * Where a fact was found. Locations render without absolute paths, so output that contains them is the same on
 * every machine: a container is a display name such as {@code spring-core-5.3.31.jar} or {@code classes:main}.
 */
public sealed interface Location extends Comparable<Location> permits Location.Nowhere, Location.InResource, Location.InCode {
    Location NOWHERE = new Nowhere();

    String render();

    /** As {@code rendering} shows it: {@link #render()} in full, shorter where it is short ({@link Rendering}). */
    default String render(Rendering rendering) {
        return render();
    }

    @Override
    default int compareTo(Location other) {
        return render().compareTo(other.render());
    }

    static Location resource(String container, String path) {
        return new InResource(container, path, 0);
    }

    static Location resource(String container, String path, int line) {
        return new InResource(container, path, line);
    }

    static Location type(String className) {
        return new InCode(className, "", 0, -1);
    }

    static Location member(String className, String member) {
        return new InCode(className, member, 0, -1);
    }

    static Location code(String className, String member, int line, int offset) {
        return new InCode(className, member, line, offset);
    }

    /** For facts with no single place, such as "no Spring Boot jar was found". */
    record Nowhere() implements Location {
        @Override
        public String render() {
            return "-";
        }
    }

    /** A file in a directory or archive; {@code line} is 0 when unknown. */
    record InResource(String container, String path, int line) implements Location {
        @Override
        public String render() {
            return container + "!/" + path + (line > 0 ? ":" + line : "");
        }
    }

    /**
     * A class, or a member of one. {@code className} is the binary name with dots; {@code member} is
     * {@code name(descriptor)} for methods, {@code name} for fields, empty for the class itself.
     * {@code line} is 0 and {@code offset} is -1 when unknown.
     */
    record InCode(String className, String member, int line, int offset) implements Location {
        @Override
        public String render() {
            StringBuilder out = new StringBuilder(className);
            if (!member.isEmpty()) {
                out.append('#').append(member);
            }
            if (line > 0) {
                out.append(':').append(line);
            }
            if (offset >= 0) {
                out.append('@').append(offset);
            }
            return out.toString();
        }

        /**
         * Short: {@code f.r.OrderService#cached:18}, the class as {@code rendering} names it, the member's name without
         * its descriptor ({@code new} for a constructor), and the line, or the offset where the line isn't known.
         */
        @Override
        public String render(Rendering rendering) {
            if (rendering.full()) {
                return render();
            }
            StringBuilder out = new StringBuilder(rendering.className(className));
            if (!member.isEmpty()) {
                int paren = member.indexOf('(');
                String name = paren < 0 ? member : member.substring(0, paren);
                out.append('#').append(name.equals("<init>") ? "new" : name);
            }
            if (line > 0) {
                out.append(':').append(line);
            } else if (offset >= 0) {
                out.append('@').append(offset);
            }
            return out.toString();
        }
    }
}
