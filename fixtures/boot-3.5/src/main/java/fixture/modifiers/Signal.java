package fixture.modifiers;

/** A sealed hierarchy: a record (implicitly final) and a non-sealed class, which the class file doesn't mark. */
public sealed interface Signal permits Signal.Start, Signal.Stop {
    record Start(String reason) implements Signal {
    }

    non-sealed class Stop implements Signal {
    }
}
