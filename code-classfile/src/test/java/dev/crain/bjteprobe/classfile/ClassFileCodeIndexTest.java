package dev.crain.bjteprobe.classfile;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.ClassEntry;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.Hierarchy;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ParamInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import dev.crain.bjteprobe.testkit.SyntheticArchives;
import dev.crain.bjteprobe.testkit.TreeText;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

class ClassFileCodeIndexTest {
    /** Library types whose shape changed between generations. */
    private static final List<String> LIBRARY_PROBES = List.of(
            "org.springframework.web.bind.annotation.GetMapping",
            "org.springframework.security.config.annotation.web.configuration.EnableWebSecurity",
            "org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity",
            "org.springframework.http.HttpMethod");

    private Input input;

    @AfterEach
    void close() {
        if (input != null) {
            input.close();
        }
    }

    private CodeIndex index(Fixture.SourceSet sourceSet) {
        Input.class.getName();
        var builder = Inputs.builder();
        sourceSet.classes().forEach(builder::application);
        builder.application(sourceSet.resources());
        sourceSet.libraries().forEach(library -> builder.library(library.path()));
        input = builder.librariesComplete(true).build();
        return ClassFileCodeIndex.of(input);
    }

    @ParameterizedTest
    @FixtureSource
    void applicationTypesMatchGolden(Fixture fixture) {
        CodeIndex index = index(fixture.main());
        TreeText out = new TreeText();
        index.applicationTypes().forEach(type -> IndexDump.type(out, type));
        Golden.assertMatches("index/" + fixture.name() + ".txt", out.toString());
        assertThat(index.diagnostics()).extracting(Diagnostic::code).doesNotContain("DUPLICATE_CLASS", "UNREADABLE_CLASS");
    }

    /** The application's names, without listing the libraries: what classes() lists for the application, in its order. */
    @ParameterizedTest
    @FixtureSource
    void applicationNamesAreTheApplicationsClassesInOrder(Fixture fixture) {
        CodeIndex index = index(fixture.main());
        List<TypeName> listed = index.classes().stream()
                .filter(entry -> entry.origin() == Origin.APPLICATION)
                .map(ClassEntry::name)
                .toList();
        assertThat(index.applicationNames()).isNotEmpty().containsExactlyElementsOf(listed);
        assertThat(index.applicationTypes()).extracting(TypeInfo::name).containsExactlyInAnyOrderElementsOf(listed);
    }

    /** GetMapping's defaults, EnableWebSecurity's meta-annotations, HttpMethod's kind: each generation differs. */
    @ParameterizedTest
    @FixtureSource
    void libraryTypesShowTheirGeneration(Fixture fixture) {
        CodeIndex index = index(fixture.main());
        TreeText out = new TreeText();
        for (String probe : LIBRARY_PROBES) {
            TypeInfo type = index.type(TypeName.of(probe)).orElseThrow();
            out.nest(type.kind() + " " + type.name() + " from " + type.source(), () -> {
                type.annotations().forEach(annotation -> out.line(annotation.render()));
                type.methods().stream()
                        .filter(method -> type.kind() == TypeInfo.Kind.ANNOTATION)
                        .forEach(method -> IndexDump.method(out, method));
            });
        }
        Golden.assertMatches("index/" + fixture.name() + "-library.txt", out.toString());
    }

    @ParameterizedTest
    @FixtureSource
    void hierarchySpansApplicationLibrariesAndJdk(Fixture fixture) {
        Hierarchy hierarchy = index(fixture.main()).hierarchy();
        String servlet = fixture.bootMajor() >= 3 ? "jakarta.servlet" : "javax.servlet";
        TypeName filter = TypeName.of("fixture.web.AuditFilter");
        assertThat(hierarchy.superclasses(filter)).containsExactly(
                TypeName.of("org.springframework.web.filter.OncePerRequestFilter"),
                TypeName.of("org.springframework.web.filter.GenericFilterBean"),
                TypeName.OBJECT);
        assertThat(hierarchy.isSubtype(filter, TypeName.of(servlet + ".Filter"))).isEqualTo(Tri.TRUE);
        assertThat(hierarchy.isSubtype(filter, TypeName.of("java.util.List"))).isEqualTo(Tri.FALSE);
        assertThat(hierarchy.applicationSubtypes(TypeName.of("fixture.generics.Repository")))
                .containsExactly(TypeName.of("fixture.generics.BaseRepository"), TypeName.of("fixture.generics.GreetingRepository"));

        MethodKey doFilter = new MethodKey("doFilter",
                "(L" + servlet.replace('.', '/') + "/ServletRequest;L" + servlet.replace('.', '/') + "/ServletResponse;L"
                        + servlet.replace('.', '/') + "/FilterChain;)V");
        assertThat(hierarchy.dispatch(filter, new MethodRef(TypeName.of(servlet + ".Filter"), doFilter))).map(method -> method.ref().owner())
                .contains(TypeName.of("org.springframework.web.filter.OncePerRequestFilter"));
        assertThat(hierarchy.resolve(filter, new MethodKey("toString", "()Ljava/lang/String;"))).map(method -> method.ref().owner())
                .contains(TypeName.OBJECT);
        // A default method is what an implementation without its own override runs.
        assertThat(hierarchy.dispatch(TypeName.of("fixture.generics.GreetingRepository"),
                new MethodRef(TypeName.of("fixture.generics.Repository"), new MethodKey("count", "()J"))))
                .map(method -> method.ref().owner())
                .contains(TypeName.of("fixture.generics.Repository"));
    }

    /**
     * Overriding and selection as the JVM decides them (JVMS 5.4.5, 5.4.6), on the reach application's access scenario
     * ({@code fixture.reach.access}): a subclass method beside a private method, or beside a package-private one of
     * another package, overrides nothing and never runs for a call naming it; one in the same package does, and so does
     * one in another package that overrides it through a class between.
     */
    @ParameterizedTest
    @FixtureSource
    void overridingFollowsTheJvmsAccessRules(Fixture fixture) {
        CodeIndex index = index(fixture.sourceSet("reach"));
        Hierarchy hierarchy = index.hierarchy();
        String access = "fixture.reach.access.";
        MethodKey post = new MethodKey("post", "()V");
        MethodKey rate = new MethodKey("rate", "()V");
        MethodKey charge = new MethodKey("charge", "()V");
        MethodKey levy = new MethodKey("levy", "()V");

        assertThat(hierarchy.dispatch(TypeName.of(access + "AuditedLedger"), new MethodRef(TypeName.of(access + "Ledger"), post)))
                .map(MethodInfo::ref).contains(new MethodRef(TypeName.of(access + "Ledger"), post));
        assertThat(hierarchy.dispatch(TypeName.of(access + "other.ForeignTariff"), new MethodRef(TypeName.of(access + "Tariff"), rate)))
                .map(MethodInfo::ref).contains(new MethodRef(TypeName.of(access + "Tariff"), rate));
        assertThat(hierarchy.dispatch(TypeName.of(access + "LocalFee"), new MethodRef(TypeName.of(access + "Fee"), charge)))
                .map(MethodInfo::ref).contains(new MethodRef(TypeName.of(access + "LocalFee"), charge));
        assertThat(hierarchy.dispatch(TypeName.of(access + "other.CityToll"), new MethodRef(TypeName.of(access + "Toll"), levy)))
                .map(MethodInfo::ref).contains(new MethodRef(TypeName.of(access + "other.CityToll"), levy));
        // A call naming the subclass's own method runs it.
        assertThat(hierarchy.dispatch(TypeName.of(access + "other.ForeignTariff"), new MethodRef(TypeName.of(access + "other.ForeignTariff"), rate)))
                .map(MethodInfo::ref).contains(new MethodRef(TypeName.of(access + "other.ForeignTariff"), rate));

        assertThat(hierarchy.overrides(method(index, access + "AuditedLedger", post), method(index, access + "Ledger", post))).isEqualTo(Tri.FALSE);
        assertThat(hierarchy.overrides(method(index, access + "other.ForeignTariff", rate), method(index, access + "Tariff", rate)))
                .isEqualTo(Tri.FALSE);
        assertThat(hierarchy.overrides(method(index, access + "LocalFee", charge), method(index, access + "Fee", charge))).isEqualTo(Tri.TRUE);
        assertThat(hierarchy.overrides(method(index, access + "other.CityToll", levy), method(index, access + "OpenToll", levy)))
                .isEqualTo(Tri.TRUE);
        assertThat(hierarchy.overrides(method(index, access + "other.CityToll", levy), method(index, access + "Toll", levy))).isEqualTo(Tri.TRUE);
        assertThat(hierarchy.overrides(method(index, access + "Toll", levy), method(index, access + "Toll", levy))).isEqualTo(Tri.TRUE);
    }

    private static MethodInfo method(CodeIndex index, String type, MethodKey key) {
        return index.type(TypeName.of(type)).flatMap(info -> info.method(key)).orElseThrow();
    }

    @ParameterizedTest
    @FixtureSource
    void typeArgumentsFollowTypeVariablesThroughSupertypes(Fixture fixture) {
        Hierarchy hierarchy = index(fixture.main()).hierarchy();
        Optional<List<GenericType>> arguments = hierarchy.typeArguments(
                TypeName.of("fixture.generics.GreetingRepository"), TypeName.of("fixture.generics.Repository"));
        assertThat(arguments).hasValueSatisfying(list -> assertThat(list).extracting(GenericType::render)
                .containsExactly("fixture.web.Greeting", "java.lang.Long"));
        assertThat(hierarchy.typeArguments(TypeName.of("fixture.generics.BaseRepository"), TypeName.of("fixture.generics.Repository")))
                .hasValueSatisfying(list -> assertThat(list).extracting(GenericType::render).containsExactly("T", "java.lang.Long"));
        assertThat(hierarchy.typeArguments(TypeName.of("fixture.web.AuditFilter"), TypeName.of("fixture.generics.Repository"))).isEmpty();
    }

    /**
     * A supertype as a class declares it, with its enclosing class's type arguments for an inner class, whose methods may
     * return them. Security's HttpSecurity and channel registry are the same in 5.7.11, 6.5.11 and 7.2.0 (javap).
     */
    @ParameterizedTest
    @FixtureSource
    void supertypesKeepTheirEnclosingClassesTypeArguments(Fixture fixture) {
        Hierarchy hierarchy = index(fixture.main()).hierarchy();
        String config = "org.springframework.security.config.annotation.";
        TypeName http = TypeName.of(config + "web.builders.HttpSecurity");
        assertThat(hierarchy.supertype(http, TypeName.of(config + "AbstractSecurityBuilder"))).map(GenericType::render)
                .contains(config + "AbstractSecurityBuilder<org.springframework.security.web.DefaultSecurityFilterChain>");
        TypeName registry = TypeName.of(config + "web.configurers.ChannelSecurityConfigurer$ChannelRequestMatcherRegistry");
        // Its own type: the enclosing configurer's H, which its and() returns.
        assertThat(hierarchy.supertype(registry, registry)).map(GenericType::render)
                .contains(config + "web.configurers.ChannelSecurityConfigurer<H>.ChannelRequestMatcherRegistry");
        // AbstractRequestMatcherRegistry<C>, whose anyRequest() returns C: the enclosing configurer's RequiresChannelUrl.
        Optional<GenericType.Declared> matchers = hierarchy.supertype(registry, TypeName.of(config + "web.AbstractRequestMatcherRegistry"));
        assertThat(matchers).map(GenericType::render)
                .contains(config + "web.AbstractRequestMatcherRegistry<" + config + "web.configurers.ChannelSecurityConfigurer<H>.RequiresChannelUrl>");
        assertThat(matchers.get().arguments().getFirst()).isInstanceOfSatisfying(GenericType.Declared.class,
                url -> assertThat(url.outer()).map(GenericType::render).contains(config + "web.configurers.ChannelSecurityConfigurer<H>"));
        assertThat(hierarchy.typeArguments(registry, TypeName.of(config + "web.AbstractRequestMatcherRegistry")))
                .hasValueSatisfying(list -> assertThat(list).hasSize(1));
        assertThat(hierarchy.supertype(http, registry)).isEmpty();
    }

    @Test
    void parameterNamesRecordWhereTheyCameFrom() {
        Fixture fixture = Fixtures.named("boot-4.2");
        CodeIndex withParameters = index(fixture.main());
        ParamInfo name = greet(withParameters, "fixture.web.GreetingController").params().getFirst();
        assertThat(name.name()).contains("name");
        assertThat(name.nameSource()).isEqualTo(ParamInfo.NameSource.METHOD_PARAMETERS);
        close();

        CodeIndex withoutParameters = index(fixture.sourceSet("noparams"));
        MethodInfo get = withoutParameters.type(TypeName.of("fixture.noparams.NoParamsController")).orElseThrow()
                .methods("get").getFirst();
        assertThat(get.params().getFirst().name()).contains("id");
        assertThat(get.params().getFirst().nameSource()).isEqualTo(ParamInfo.NameSource.LOCAL_VARIABLE_TABLE);
        // An interface method has no code, so no local variable table either.
        MethodInfo findById = withoutParameters.type(TypeName.of("fixture.generics.Repository")).orElseThrow()
                .methods("findById").getFirst();
        assertThat(findById.params().getFirst().nameSource()).isIn(ParamInfo.NameSource.METHOD_PARAMETERS, ParamInfo.NameSource.NONE);
    }

    @Test
    void missingTypesAreReportedNotThrown() {
        Fixture fixture = Fixtures.named("boot-3.5");
        var builder = Inputs.builder();
        fixture.main().classes().forEach(builder::application);
        input = builder.build();
        CodeIndex index = ClassFileCodeIndex.of(input);
        TypeName filter = TypeName.of("fixture.web.AuditFilter");
        assertThat(index.origin(filter)).isEqualTo(Origin.APPLICATION);
        assertThat(index.origin(TypeName.of("org.springframework.web.filter.OncePerRequestFilter"))).isEqualTo(Origin.MISSING);
        assertThat(index.origin(TypeName.of("java.lang.String"))).isEqualTo(Origin.JDK);
        assertThat(index.hierarchy().superclasses(filter)).containsExactly(TypeName.of("org.springframework.web.filter.OncePerRequestFilter"));
        assertThat(index.hierarchy().isSubtype(filter, TypeName.of("jakarta.servlet.Filter"))).isEqualTo(Tri.UNKNOWN);
        assertThat(index.missingTypes()).contains(TypeName.of("org.springframework.web.filter.OncePerRequestFilter"));
    }

    @Test
    void anApplicationClassHidesALibraryCopy(@TempDir Path dir) {
        Fixture fixture = Fixtures.named("boot-3.5");
        Path archive = SyntheticArchives.bootArchive(fixture, fixture.main(), SyntheticArchives.Layout.LAUNCH_JAR, dir,
                SyntheticArchives.Option.DUPLICATE_CLASS);
        input = Inputs.archive(archive);
        CodeIndex index = ClassFileCodeIndex.of(input);
        assertThat(index.type(TypeName.of("fixture.FixtureApplication"))).hasValueSatisfying(type ->
                assertThat(type.source()).isEqualTo("BOOT-INF/classes"));
        assertThat(index.diagnostics()).filteredOn(diagnostic -> diagnostic.code().equals("DUPLICATE_CLASS"))
                .singleElement()
                .satisfies(diagnostic -> assertThat(diagnostic.message())
                        .isEqualTo("fixture.FixtureApplication in BOOT-INF/classes hides the copy in BOOT-INF/lib/duplicate-classes-1.0.jar"));
    }

    @Test
    void annotationDefaultsComeFromTheAnnotationType() {
        CodeIndex index = index(Fixtures.named("boot-2.7").main());
        TypeInfo global = index.type(TypeName.of(
                "org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity")).orElseThrow();
        assertThat(global.methods("prePostEnabled").getFirst().annotationDefault()).contains(new AnnotationValue.Prim(false));
        TypeInfo method = index.type(TypeName.of(
                "org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity")).orElseThrow();
        assertThat(method.methods("prePostEnabled").getFirst().annotationDefault()).contains(new AnnotationValue.Prim(true));
    }

    @Test
    void resourcesAreFoundInEverySource() {
        CodeIndex index = index(Fixtures.named("boot-2.7").main());
        assertThat(index.resources("META-INF/spring.factories")).extracting(resource -> resource.source())
                .startsWith("build/resources/main")
                .contains("spring-boot-autoconfigure-2.7.18.jar", "spring-boot-2.7.18.jar");
        assertThat(index.resourcesUnder("META-INF/spring/", Origin.APPLICATION)).extracting(resource -> resource.path())
                .containsExactly("META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports");
    }

    private static MethodInfo greet(CodeIndex index, String type) {
        return index.type(TypeName.of(type)).orElseThrow().methods("greet").getFirst();
    }
}
