package dev.crain.bjteprobe.springdata;

import dev.crain.bjteprobe.code.AnnotationInfo;
import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.codequery.LiveCodeContributor;
import dev.crain.bjteprobe.core.Tri;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The springData domain's {@code ignoreDeadCode} rules, run where the springData domain is in scope, or a domain that
 * includes it ({@code spring}). On the first call, for each application repository interface (one that extends Spring
 * Data's {@code Repository}, or is annotated {@code @RepositoryDefinition}; not one marked {@code @NoRepositoryBean}):
 * <ul>
 *   <li>the repository is made: Spring Data's proxy implements it, so its default methods may run;</li>
 *   <li>for it and each of its application superinterfaces (a fragment interface), each application class whose simple
 *       name is that interface's simple name followed by an implementation postfix is made: Spring Data finds a
 *       fragment's implementation by that name ({@code RepositoryCustom} → {@code RepositoryCustomImpl}) and makes it.
 *       The postfixes are {@code Impl} and every non-empty {@code repositoryImplementationPostfix} an annotation on
 *       an application class sets ({@code @EnableJpaRepositories(repositoryImplementationPostfix = "Fragment")}).
 *       The repositories' base packages aren't read: a class of that name in any package is kept (generous, as for
 *       {@code @ServletComponentScan}).</li>
 * </ul>
 */
public final class SpringDataLiveCode implements LiveCodeContributor {
    private static final String DEFAULT_POSTFIX = "Impl";
    private static final String POSTFIX_ATTRIBUTE = "repositoryImplementationPostfix";

    @Override
    public String domain() {
        return SpringDataSchema.DOMAIN;
    }

    @Override
    public void contribute(LiveCode.Round round) {
        if (!round.first()) {
            return;
        }
        Set<String> repository = round.names(SpringDataVocabulary.REPOSITORY);
        Set<String> definition = round.names(SpringDataVocabulary.REPOSITORY_DEFINITION);
        Set<String> noBean = round.names(SpringDataVocabulary.NO_REPOSITORY_BEAN);
        Set<String> postfixes = new TreeSet<>(List.of(DEFAULT_POSTFIX));
        Map<String, List<TypeName>> bySimpleName = new HashMap<>();
        List<TypeInfo> repositories = new ArrayList<>();
        for (TypeInfo type : round.index().applicationTypes()) {
            bySimpleName.computeIfAbsent(type.name().simpleName(), key -> new ArrayList<>()).add(type.name());
            for (AnnotationInfo annotation : type.annotations()) {
                annotation.value(POSTFIX_ATTRIBUTE).filter(AnnotationValue.Str.class::isInstance).map(value -> ((AnnotationValue.Str) value).value())
                        .filter(postfix -> !postfix.isEmpty()).ifPresent(postfixes::add);
            }
            if (!type.isInterface() || type.kind() == TypeInfo.Kind.ANNOTATION || has(type, noBean)) {
                continue;
            }
            boolean extendsRepository = repository.stream().anyMatch(name -> !type.name().binaryName().equals(name)
                    && round.index().hierarchy().isSubtype(type.name(), TypeName.of(name)) != Tri.FALSE);
            if (extendsRepository || has(type, definition)) {
                repositories.add(type);
            }
        }
        for (TypeInfo type : repositories) {
            round.made(type.name());
            List<TypeName> fragments = new ArrayList<>();
            fragments.add(type.name());
            round.index().hierarchy().supertypes(type.name()).stream().filter(supertype -> round.index().origin(supertype) == Origin.APPLICATION)
                    .forEach(fragments::add);
            for (TypeName fragment : fragments) {
                for (String postfix : postfixes) {
                    bySimpleName.getOrDefault(fragment.simpleName() + postfix, List.of()).forEach(round::made);
                }
            }
        }
    }

    private static boolean has(TypeInfo type, Set<String> annotations) {
        return type.annotations().stream().anyMatch(annotation -> annotations.contains(annotation.type().binaryName()));
    }
}
