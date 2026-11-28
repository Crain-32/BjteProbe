package dev.crain.bjteprobe.code.ir;

/** An SSA value: defined once, by a parameter, a phi or an assignment. Ids are dense and stable per lifting. */
public record Var(int id) implements Comparable<Var> {
    @Override
    public int compareTo(Var other) {
        return Integer.compare(id, other.id);
    }

    @Override
    public String toString() {
        return "v" + id;
    }
}
