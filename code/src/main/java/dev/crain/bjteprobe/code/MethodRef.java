package dev.crain.bjteprobe.code;

/** A method of a particular class: {@code com.acme.Greeter#greet(Ljava/lang/String;)Lcom/acme/Greeting;}. */
public record MethodRef(TypeName owner, MethodKey key) implements Comparable<MethodRef> {
    public static MethodRef of(TypeName owner, String name, String descriptor) {
        return new MethodRef(owner, new MethodKey(name, descriptor));
    }

    public String name() {
        return key.name();
    }

    public String descriptor() {
        return key.descriptor();
    }

    public String render() {
        return owner.binaryName() + "#" + key.render();
    }

    @Override
    public int compareTo(MethodRef other) {
        return render().compareTo(other.render());
    }

    @Override
    public String toString() {
        return render();
    }
}
