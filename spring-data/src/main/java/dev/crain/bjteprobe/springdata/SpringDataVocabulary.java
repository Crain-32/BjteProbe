package dev.crain.bjteprobe.springdata;

import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.VersionRange;
import java.util.List;

/**
 * What the {@code springData} domain reads: Spring Data Commons' repository marker interface,
 * {@code @RepositoryDefinition} and {@code @NoRepositoryBean}.
 */
public final class SpringDataVocabulary {
    static final Component SPRING_DATA = new Component("spring-data-commons");

    /** {@code Repository}: an application interface that extends it is a repository Spring Data implements. */
    public static final TypeSym REPOSITORY = type("Repository", "org.springframework.data.repository.Repository");
    /** {@code @RepositoryDefinition}: a repository that extends nothing of Spring Data's. */
    public static final TypeSym REPOSITORY_DEFINITION = type("RepositoryDefinition", "org.springframework.data.repository.RepositoryDefinition");
    /** {@code @NoRepositoryBean}: an intermediate interface Spring Data makes no repository of. */
    public static final TypeSym NO_REPOSITORY_BEAN = type("NoRepositoryBean", "org.springframework.data.repository.NoRepositoryBean");

    private SpringDataVocabulary() {
    }

    /** Every symbol this class declares. */
    public static List<Symbol> symbols() {
        return List.of(REPOSITORY, REPOSITORY_DEFINITION, NO_REPOSITORY_BEAN);
    }

    private static TypeSym type(String id, String name) {
        return new TypeSym("springData." + id, List.of(new Candidate(name, SPRING_DATA, VersionRange.ALL)));
    }
}
