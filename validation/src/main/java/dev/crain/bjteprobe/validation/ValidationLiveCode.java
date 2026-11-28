package dev.crain.bjteprobe.validation;

import dev.crain.bjteprobe.code.AnnotationInfo;
import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.codequery.LiveCodeContributor;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * The validation domain's {@code ignoreDeadCode} rules, run where the validation domain is in scope, or a domain that
 * includes it ({@code spring}); {@code LiveDomainsTest}'s {@code typeUseConstraint} probes the type-use case:
 * <ul>
 *   <li><b>A constraint's validators:</b> every class an application constraint annotation names in its
 *       {@code @Constraint(validatedBy = ..)} is made (every method of it reached), whether or not a reached class uses
 *       the constraint where the engine can see it: a type-use constraint ({@code List<@TuCheck String>}) is written in
 *       a {@code RuntimeVisibleTypeAnnotations} attribute the code model doesn't read, and the validator runs all the
 *       same (Hibernate Validator reads container element constraints from the annotated type). Generous: a validator
 *       of a constraint nothing uses stays live too.</li>
 *   <li><b>Constrained getters:</b> a getter ({@code getX()}, {@code isX()}) of a reached class that carries a
 *       constraint ({@code @AssertTrue boolean isConsistent()}) is called by the validator when it validates the
 *       object.</li>
 * </ul>
 */
public final class ValidationLiveCode implements LiveCodeContributor {
    @Override
    public String domain() {
        return ValidationSchema.DOMAIN;
    }

    @Override
    public void contribute(LiveCode.Round round) {
        Set<String> constraint = round.names(ValidationVocabulary.CONSTRAINT);
        if (round.first()) {
            for (TypeInfo type : round.index().applicationTypes()) {
                if (type.kind() != TypeInfo.Kind.ANNOTATION) {
                    continue;
                }
                for (AnnotationInfo annotation : type.annotations()) {
                    if (constraint.contains(annotation.type().binaryName())) {
                        annotation.value("validatedBy").ifPresent(value -> validators(value, round));
                    }
                }
            }
        }
        Map<TypeName, Boolean> constraints = new HashMap<>();
        for (TypeName name : round.classesSince()) {
            round.index().type(name).ifPresent(type -> {
                for (MethodInfo method : type.methods()) {
                    if (getter(method) && method.annotations().stream().anyMatch(annotation -> constraints.computeIfAbsent(annotation.type(),
                            key -> round.index().type(key).filter(info -> info.annotations().stream().anyMatch(meta -> constraint.contains(meta.type().binaryName())))
                                    .isPresent()))) {
                        round.entry(method.ref());
                    }
                }
            });
        }
    }

    private static boolean getter(MethodInfo method) {
        return !method.isStatic() && method.params().isEmpty() && (method.name().startsWith("get") || method.name().startsWith("is"));
    }

    private static void validators(AnnotationValue value, LiveCode.Round round) {
        switch (value) {
            case AnnotationValue.ClassLit literal -> {
                if (literal.type() instanceof JvmType.Reference reference && round.index().origin(reference.name()) == Origin.APPLICATION) {
                    round.made(reference.name());
                }
            }
            case AnnotationValue.Arr array -> array.values().forEach(each -> validators(each, round));
            default -> {
            }
        }
    }
}
