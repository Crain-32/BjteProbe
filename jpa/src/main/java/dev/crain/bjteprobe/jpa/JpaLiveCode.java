package dev.crain.bjteprobe.jpa;

import dev.crain.bjteprobe.code.AnnotationInfo;
import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.codequery.LiveCodeContributor;
import dev.crain.bjteprobe.core.Symbol;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The jpa domain's {@code ignoreDeadCode} rules, run where the jpa domain is in scope, or a domain that includes it
 * ({@code spring}):
 * <ul>
 *   <li>every application class annotated {@code @Entity}, {@code @MappedSuperclass}, {@code @Embeddable} or
 *       {@code @Converter} is made (every method of it reached): the provider makes entities by their no-argument
 *       constructor, reads and writes their properties (property access calls the getters and setters), and calls their
 *       lifecycle callbacks ({@code @PrePersist}, {@code @PostLoad}, ...); generous, whether or not the provider is
 *       configured to manage the class (its packages aren't read, as for {@code @ServletComponentScan});</li>
 *   <li>each class value of a persistence annotation on a reached class or its members ({@code @EntityListeners},
 *       {@code @Convert(converter = ..)}, {@code @IdClass}, a result mapping's constructor class) is made: the provider
 *       makes it and calls its callbacks.</li>
 * </ul>
 */
public final class JpaLiveCode implements LiveCodeContributor {
    @Override
    public String domain() {
        return JpaSchema.DOMAIN;
    }

    @Override
    public void contribute(LiveCode.Round round) {
        if (round.first()) {
            Set<String> managed = names(round, JpaVocabulary.MANAGED);
            for (TypeInfo type : round.index().applicationTypes()) {
                if (type.annotations().stream().anyMatch(annotation -> managed.contains(annotation.type().binaryName()))) {
                    round.made(type.name());
                }
            }
        }
        Set<String> valued = names(round, JpaVocabulary.CLASS_VALUED);
        for (TypeName name : round.classesSince()) {
            round.index().type(name).ifPresent(type -> {
                List<AnnotationInfo> all = new ArrayList<>(type.annotations());
                type.methods().stream().map(MethodInfo::annotations).forEach(all::addAll);
                type.fields().stream().map(FieldInfo::annotations).forEach(all::addAll);
                for (AnnotationInfo annotation : all) {
                    if (valued.contains(annotation.type().binaryName())) {
                        annotation.values().values().forEach(value -> classes(value, round));
                    }
                }
            });
        }
    }

    private static void classes(AnnotationValue value, LiveCode.Round round) {
        switch (value) {
            case AnnotationValue.ClassLit literal -> {
                if (literal.type() instanceof JvmType.Reference reference && round.index().origin(reference.name()) == Origin.APPLICATION) {
                    round.made(reference.name());
                }
            }
            case AnnotationValue.Nested nested -> nested.annotation().values().values().forEach(each -> classes(each, round));
            case AnnotationValue.Arr array -> array.values().forEach(each -> classes(each, round));
            default -> {
            }
        }
    }

    private static Set<String> names(LiveCode.Round round, List<? extends Symbol> symbols) {
        Set<String> names = new HashSet<>();
        symbols.forEach(symbol -> names.addAll(round.names(symbol)));
        return names;
    }
}
