package dev.crain.bjteprobe.validation;

import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.VersionRange;
import java.util.List;

/**
 * What the validation domain reads: Bean Validation's {@code @Constraint}, javax before Bean Validation 3.0 and jakarta
 * from it; every spelling a candidate, the classpath decides.
 */
public final class ValidationVocabulary {
    static final Component VALIDATION = new Component("validation-api");

    /** A constraint annotation's meta-annotation; {@code validatedBy} names its validators. */
    public static final TypeSym CONSTRAINT = new TypeSym("validation.Constraint", List.of(
            new Candidate("javax.validation.Constraint", VALIDATION, VersionRange.ALL),
            new Candidate("jakarta.validation.Constraint", VALIDATION, VersionRange.ALL)));

    private ValidationVocabulary() {
    }

    /** Every symbol this class declares. */
    public static List<Symbol> symbols() {
        return List.of(CONSTRAINT);
    }
}
