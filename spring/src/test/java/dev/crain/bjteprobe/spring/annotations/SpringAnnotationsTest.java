package dev.crain.bjteprobe.spring.annotations;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.AnnotationMerger;
import dev.crain.bjteprobe.code.annotations.Merged;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations.Search;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import dev.crain.bjteprobe.testkit.TreeText;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

class SpringAnnotationsTest {
    private static final TypeName REQUEST_MAPPING = TypeName.of("org.springframework.web.bind.annotation.RequestMapping");
    private static final TypeName COMPONENT = TypeName.of("org.springframework.stereotype.Component");
    private static final TypeName CONFIGURATION = TypeName.of("org.springframework.context.annotation.Configuration");
    private static final TypeName PATH_VARIABLE = TypeName.of("org.springframework.web.bind.annotation.PathVariable");

    private FixtureScan scan;
    private AnnotationMerger annotations;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    private MergedAnnotations annotations(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        boolean conventionOverrides = scan.rows(AnnotationFacts.ANNOTATION_SEMANTICS).stream()
                .anyMatch(row -> row.value().conventionOverrides() == Tri.TRUE);
        annotations = SpringAnnotations.create(scan.scan(), conventionOverrides);
        return annotations;
    }

    private Annotated.OnMethod method(String type, String name) {
        TypeInfo info = scan.index().type(TypeName.of(type)).orElseThrow();
        MethodInfo method = info.methods(name).stream().filter(candidate -> !candidate.isSynthetic()).findFirst().orElseThrow();
        return new Annotated.OnMethod(method.ref());
    }

    private static Annotated.OnType type(String name) {
        return new Annotated.OnType(TypeName.of(name));
    }

    @ParameterizedTest
    @FixtureSource
    void composedMappingsBecomeRequestMappings(Fixture fixture) {
        MergedAnnotations merged = annotations(fixture);
        Merged get = merged.find(method("fixture.web.GreetingController", "greet"), REQUEST_MAPPING, Search.DIRECT).orElseThrow();
        assertThat(get.enumNames("method")).containsExactly("GET");
        assertThat(get.strings("path")).containsExactly("/{name}");
        assertThat(get.strings("value")).containsExactly("/{name}");
        assertThat(get.distance()).isEqualTo(1);
        assertThat(get.metaPath()).extracting(TypeName::simpleName).containsExactly("GetMapping", "RequestMapping");
        // GetMapping.value and .path alias RequestMapping's mirrored value/path, so they mirror each other too.
        Merged written = merged.find(method("fixture.web.GreetingController", "greet"),
                TypeName.of("org.springframework.web.bind.annotation.GetMapping"), Search.DIRECT).orElseThrow();
        assertThat(written.strings("path")).containsExactly("/{name}");

        Merged post = merged.find(method("fixture.web.NamedController", "create"), REQUEST_MAPPING, Search.DIRECT).orElseThrow();
        assertThat(post.enumNames("method")).containsExactly("POST");
        assertThat(post.strings("path")).containsExactly("/a");
        assertThat(post.strings("consumes")).containsExactly("application/json");

        Merged onClass = merged.find(type("fixture.web.NamedController"), REQUEST_MAPPING, Search.DIRECT).orElseThrow();
        assertThat(onClass.strings("value")).containsExactly("/named");
        assertThat(annotations.diagnostics()).isEmpty();
    }

    @ParameterizedTest
    @FixtureSource
    void aliasesReachThroughSeveralLevels(Fixture fixture) {
        MergedAnnotations merged = annotations(fixture);
        Merged named = merged.find(type("fixture.web.NamedController"), COMPONENT, Search.DIRECT).orElseThrow();
        assertThat(named.string("value")).contains("named");
        assertThat(named.metaPath()).extracting(TypeName::simpleName).containsExactly("RestController", "Controller", "Component");
        assertThat(merged.find(type("fixture.web.GreetingController"), COMPONENT, Search.DIRECT).orElseThrow().string("value")).contains("");
    }

    /** Spring 5.3 and 6.x apply same-named attribute overrides without @AliasFor; Spring 7 doesn't. */
    @ParameterizedTest
    @FixtureSource
    void conventionOverridesEndWithSpring7(Fixture fixture) {
        MergedAnnotations merged = annotations(fixture);
        Merged mapping = merged.find(type("fixture.annotations.ConventionController"), REQUEST_MAPPING, Search.DIRECT).orElseThrow();
        boolean spring7 = fixture.bootMajor() >= 4;
        assertThat(mapping.strings("path")).isEqualTo(spring7 ? List.of() : List.of("/api"));
        assertThat(mapping.strings("value")).isEqualTo(spring7 ? List.of() : List.of("/api"));
        assertThat(scan.relation(AnnotationFacts.ANNOTATION_SEMANTICS).strategies()).extracting(Rows.Ran::strategy)
                .containsExactly(spring7 ? "annotations.explicit-aliases-only" : "annotations.convention-overrides");
    }

    /** Security 5.x meta-annotates @EnableWebSecurity with @Configuration; 6.0 removed it. */
    @ParameterizedTest
    @FixtureSource
    void enableWebSecurityIsAConfigurationOnlyInSecurity5(Fixture fixture) {
        MergedAnnotations merged = annotations(fixture);
        Optional<Merged> configuration = merged.find(type("fixture.security.enable.EnableOnlyConfig"), CONFIGURATION, Search.DIRECT);
        assertThat(configuration.isPresent()).isEqualTo(fixture.bootMajor() == 2);
        configuration.ifPresent(found -> assertThat(found.bool("proxyBeanMethods")).contains(true));
    }

    @ParameterizedTest
    @FixtureSource
    void defaultsComeFromTheAnnotationTypes(Fixture fixture) {
        MergedAnnotations merged = annotations(fixture);
        Merged methodSecurity = merged.find(type("fixture.methodsecurity.MethodSecurityConfig"),
                TypeName.of("org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity"), Search.DIRECT).orElseThrow();
        assertThat(methodSecurity.bool("prePostEnabled")).contains(true);
        if (fixture.bootMajor() == 2) {
            Merged global = merged.find(type("fixture.methodsecurity.global.GlobalMethodSecurityConfig"),
                    TypeName.of("org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity"),
                    Search.DIRECT).orElseThrow();
            assertThat(global.bool("prePostEnabled")).contains(false);
            assertThat(global.bool("securedEnabled")).contains(true);
        }
    }

    @ParameterizedTest
    @FixtureSource
    void repeatedAnnotationsAreUnwrappedFromTheirContainer(Fixture fixture) {
        MergedAnnotations merged = annotations(fixture);
        List<Merged> all = merged.all(type("fixture.config.PropertiesConfig"), Search.DIRECT);
        assertThat(all).filteredOn(found -> found.type().simpleName().equals("PropertySource"))
                .extracting(found -> found.strings("value"))
                .containsExactly(List.of("classpath:a.properties"), List.of("classpath:b.properties"));
        assertThat(all).extracting(found -> found.type().simpleName()).contains("PropertySources", "Configuration", "Component");
    }

    @ParameterizedTest
    @FixtureSource
    void mappingsOnInterfacesAreFoundThroughTheHierarchy(Fixture fixture) {
        MergedAnnotations merged = annotations(fixture);
        Annotated.OnMethod hello = method("fixture.web.GreetingApiController", "hello");
        assertThat(merged.find(hello, REQUEST_MAPPING, Search.DIRECT)).isEmpty();
        Merged inherited = merged.find(hello, REQUEST_MAPPING, Search.TYPE_HIERARCHY).orElseThrow();
        assertThat(inherited.strings("path")).containsExactly("/hello/{who}");
        assertThat(inherited.declaredOn().render()).startsWith("fixture.web.GreetingApi#hello");

        Merged variable = merged.find(new Annotated.OnParameter(hello.method(), 0), PATH_VARIABLE, Search.TYPE_HIERARCHY).orElseThrow();
        assertThat(variable.string("name")).contains("who");
        assertThat(variable.string("value")).contains("who");
    }

    @ParameterizedTest
    @FixtureSource
    void mergedAnnotationsMatchGolden(Fixture fixture) {
        MergedAnnotations merged = annotations(fixture);
        TreeText out = new TreeText();
        for (TypeInfo type : scan.index().applicationTypes()) {
            String name = type.name().binaryName();
            if (!(name.startsWith("fixture.web.") || name.startsWith("fixture.annotations.") || name.startsWith("fixture.security.enable.")
                    || name.equals("fixture.FixtureApplication"))) {
                continue;
            }
            out.nest(name, () -> {
                merged.all(new Annotated.OnType(type.name()), Search.TYPE_HIERARCHY).forEach(found -> out.line(found.render()));
                for (MethodInfo method : type.methods()) {
                    List<Merged> onMethod = merged.all(new Annotated.OnMethod(method.ref()), Search.TYPE_HIERARCHY);
                    if (!onMethod.isEmpty()) {
                        out.nest(method.key().render(), () -> onMethod.forEach(found -> out.line(found.render())));
                    }
                }
            });
        }
        Golden.assertMatches("annotations/" + fixture.name() + ".txt", out.toString());
    }
}
