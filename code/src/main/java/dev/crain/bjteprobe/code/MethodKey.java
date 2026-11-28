package dev.crain.bjteprobe.code;

/** A method's name and erased descriptor: what overriding and resolution compare. */
public record MethodKey(String name, String descriptor) implements Comparable<MethodKey> {
    public String render() {
        return name + descriptor;
    }

    @Override
    public int compareTo(MethodKey other) {
        return render().compareTo(other.render());
    }

    @Override
    public String toString() {
        return render();
    }
}
