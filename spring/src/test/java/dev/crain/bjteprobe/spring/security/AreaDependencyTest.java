package dev.crain.bjteprobe.spring.security;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.query.schema.Domain;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.Schema;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Which area may use which (see docs/architecture.md): lineage may use outbound, and nothing else crosses. There is no
 * {@code endpoints} area: its facts are spring.web's, a shared package. The shared packages under {@code spring}
 * ({@code beans}, {@code grammar}, {@code vocabulary}, {@code web}, ...) use no area, and every area may use them;
 * {@code SpringSchema}, which registers every area's names, is the one exception. Read from the main sources: an
 * import, a static import or a qualified name in code (comments are left out) is a use. Areas that don't exist yet are
 * checked once they do.
 *
 * <p>Each area registers its names under its own domain, {@code spring.<area>}, so {@code with domain spring.security}
 * brings in the security area and no other.
 */
class AreaDependencyTest {
    private static final String ROOT = "dev.crain.bjteprobe.spring";
    private static final Path SOURCES = Path.of("src/main/java/dev/crain/bjteprobe/spring");

    /** Each area and the areas it may use. */
    private static final Map<String, Set<String>> ALLOWED = Map.of(
            "security", Set.of(),
            "outbound", Set.of(),
            "lineage", Set.of("outbound"));

    /** Registers every area's relations and strategies. */
    private static final Set<String> REGISTRY = Set.of("SpringSchema.java");

    private static final Pattern USE = Pattern.compile("\\b" + Pattern.quote(ROOT) + "\\.(" + String.join("|", ALLOWED.keySet()) + ")\\b");
    private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);

    @Test
    void areasUseOnlyTheAreasTheyMay() {
        assertThat(SOURCES.resolve("security")).as("the security area exists, so the rule is checked").isDirectory();
        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                Optional<String> area = area(file);
                if (area.isEmpty() && REGISTRY.contains(SOURCES.relativize(file).toString())) {
                    continue;
                }
                Set<String> allowed = area.map(ALLOWED::get).orElse(Set.of());
                Matcher use = USE.matcher(COMMENTS.matcher(Files.readString(file)).replaceAll(" "));
                while (use.find()) {
                    String used = use.group(1);
                    if (!area.equals(Optional.of(used)) && !allowed.contains(used)) {
                        violations.add(SOURCES.relativize(file) + " (" + area.orElse("shared") + ") uses " + used);
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        assertThat(violations).isEmpty();
    }

    /** spring.web is a shared package, not an area: no area rule names it, and it has its own domain. */
    @Test
    void webIsShared() {
        assertThat(SOURCES.resolve("web")).isDirectory();
        assertThat(ALLOWED).doesNotContainKey("web").doesNotContainKey("endpoints");
        assertThat(area(SOURCES.resolve("web/RequestPattern.java"))).isEmpty();
        assertThat(Schema.installed().domains()).contains(Domain.of("spring.web"));
        for (RelationDef<?> relation : dev.crain.bjteprobe.spring.web.PathMatching.relations()) {
            assertThat(Schema.installed().domainOf(relation)).as(relation.name()).contains(Domain.of("spring.web"));
        }
    }

    /** Every area that exists has its domain, and the security area's relations are registered under it and nowhere else. */
    @Test
    void eachAreaRegistersUnderItsOwnDomain() {
        Schema schema = Schema.installed();
        for (String area : ALLOWED.keySet()) {
            if (Files.isDirectory(SOURCES.resolve(area))) {
                assertThat(schema.domains()).as(area).contains(Domain.of("spring." + area));
            }
        }
        for (RelationDef<?> relation : SecurityDefaults.relations()) {
            assertThat(schema.domainOf(relation)).as(relation.name()).contains(Domain.of("spring.security"));
            assertThat(schema.registrations(relation.name())).as(relation.name()).hasSize(1);
        }
    }

    /** The area a source file is in: the first package under {@code spring}, when it is an area. */
    private static Optional<String> area(Path file) {
        Path relative = SOURCES.relativize(file);
        return relative.getNameCount() > 1 && ALLOWED.containsKey(relative.getName(0).toString())
                ? Optional.of(relative.getName(0).toString()) : Optional.empty();
    }

    /** The check itself: a shared package using an area, and an area using one it may not, are both caught. */
    @Test
    void theRuleCatchesCrossings() {
        Matcher use = USE.matcher("import " + ROOT + ".lineage.Lineage; " + ROOT + ".security.SecurityDefaults.X");
        List<String> found = new ArrayList<>();
        while (use.find()) {
            found.add(use.group(1));
        }
        assertThat(found).containsExactly("lineage", "security");
        assertThat(ALLOWED.get("security")).doesNotContain("lineage", "outbound");
        assertThat(area(SOURCES.resolve("security/reactive/X.java"))).contains("security");
        assertThat(area(SOURCES.resolve("beans/Bean.java"))).isEmpty();
        // A comment naming an area isn't a use.
        assertThat(USE.matcher(COMMENTS.matcher("/** see " + ROOT + ".security.X */ // " + ROOT + ".lineage.Y").replaceAll(" ")).find())
                .isFalse();
    }
}
