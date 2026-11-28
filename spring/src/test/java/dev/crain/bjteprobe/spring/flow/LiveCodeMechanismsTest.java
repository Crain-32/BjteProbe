package dev.crain.bjteprobe.spring.flow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.query.schema.Domains;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Ways Spring, a library or the JDK makes a class that a provider reading only the obvious registrations would call dead
 * under {@code ignoreDeadCode} (a wrong TRUE for {@code targets(c)}, a wrong FALSE for a customizer's ignore), in every
 * generation, each its own scan. A class named in a resource or made by a library is live; a class named by a
 * name the code builds makes nothing dead ({@link LiveCode#all()}); and a string that only looks like a package name
 * ({@code Integer.getInteger("probe.order", 3)}) leaves a dead helper dead.
 */
class LiveCodeMechanismsTest {
    private static final String COMPONENT = "@org.springframework.stereotype.Component ";
    private static final String INITIALIZING = "implements org.springframework.beans.factory.InitializingBean";

    private record Case(Map<String, String> sources, Map<String, String> resources, MethodRef live, boolean all) {
    }

    private static MethodRef method(String owner, String name, String descriptor) {
        return MethodRef.of(TypeName.of(owner), name, descriptor);
    }

    private static Map<String, String> sources(String... pairs) {
        Map<String, String> sources = new TreeMap<>();
        sources.put("probe/App.java", "package probe; @org.springframework.boot.autoconfigure.SpringBootApplication public class App { }");
        sources.put("probe/Dead.java", "package probe; public class Dead { public void dead() { } }");
        for (int i = 0; i < pairs.length; i += 2) {
            sources.put(pairs[i], pairs[i + 1]);
        }
        return sources;
    }

    private static Map<String, Case> cases(Fixture fixture) {
        String registrar = "package probe; public class %s implements org.springframework.context.annotation.ImportBeanDefinitionRegistrar { "
                + "public void registerBeanDefinitions(org.springframework.core.type.AnnotationMetadata m, "
                + "org.springframework.beans.factory.support.BeanDefinitionRegistry r) { %s } }";
        String imports = "package probe; @org.springframework.context.annotation.Configuration @org.springframework.context.annotation.Import(%s.class) "
                + "public class Cfg { }";
        MethodRef afterPropertiesSet = method("probe.Made", "afterPropertiesSet", "()V");
        String made = "package probe; public class Made " + INITIALIZING + " { public void afterPropertiesSet() { } }";
        Map<String, Case> cases = new LinkedHashMap<>();
        // Objects a library makes: Jackson's @RequestBody (jackson's rule, as spring's handler binding hands it over), the
        // data binder's form (spring's rule, not the core's). A string that looks like a package ("probe") leaves Dead
        // dead.
        cases.put("requestBody", new Case(sources("probe/Req.java", "package probe; public class Req { public Req() { } public void go() { } }",
                "probe/Ctl.java", "package probe; @org.springframework.web.bind.annotation.RestController public class Ctl { "
                        + "@org.springframework.web.bind.annotation.PostMapping(\"/r\") public int r(@org.springframework.web.bind.annotation.RequestBody Req req) { "
                        + "return Integer.getInteger(\"probe\", 3); } }"), Map.of(), method("probe.Req", "<init>", "()V"), false));
        cases.put("form", new Case(sources("probe/Form.java", "package probe; public class Form { public Form() { } public void go() { } }",
                "probe/Ctl.java", "package probe; @org.springframework.web.bind.annotation.RestController public class Ctl { "
                        + "@org.springframework.web.bind.annotation.PostMapping(\"/f\") public void f(Form form) { form.go(); } }"), Map.of(),
                method("probe.Form", "<init>", "()V"), false));
        // Named in a resource.
        cases.put("mainSources", new Case(sources("extra/MainSrc.java", "package extra; @org.springframework.context.annotation.Configuration public class MainSrc "
                + "{ @org.springframework.context.annotation.Bean Object thing() { return \"x\"; } }"), Map.of("application.properties",
                        "spring.main.sources=extra.MainSrc\nlogging.level.probe=DEBUG\n"), method("extra.MainSrc", "thing", "()Ljava/lang/Object;"), false));
        cases.put("xml", new Case(sources("probe/Made.java", made, "probe/Cfg.java", "package probe; @org.springframework.context.annotation.Configuration "
                + "@org.springframework.context.annotation.ImportResource(\"classpath:probe-beans.xml\") public class Cfg { }"), Map.of("probe-beans.xml",
                        "<beans xmlns=\"http://www.springframework.org/schema/beans\"><bean id=\"made\" class=\"probe.Made\"/></beans>\n"), afterPropertiesSet, false));
        cases.put("services", new Case(sources("probe/Spi.java", "package probe; public interface Spi { }", "probe/SpiImpl.java",
                "package probe; public class SpiImpl implements Spi { public SpiImpl() { } }"), Map.of("META-INF/services/probe.Spi", "probe.SpiImpl\n"),
                method("probe.SpiImpl", "<init>", "()V"), false));
        cases.put("nestedFactories", new Case(sources("probe/Outer.java", "package probe; public class Outer { public static class Inner implements "
                + "org.springframework.context.ApplicationListener<org.springframework.context.ApplicationEvent> { "
                + "public void onApplicationEvent(org.springframework.context.ApplicationEvent e) { } } }"), Map.of("META-INF/spring.factories",
                        "org.springframework.context.ApplicationListener=probe.Outer$Inner\n"),
                method("probe.Outer$Inner", "onApplicationEvent", "(Lorg/springframework/context/ApplicationEvent;)V"), false));
        // A registrar's package scan by a constant; a meta-annotation's @Import; a servlet initializer (a WAR's).
        cases.put("scanner", new Case(sources("probe/Cfg.java", imports.formatted("ScanReg"), "probe/ScanReg.java", registrar.formatted("ScanReg",
                "new org.springframework.context.annotation.ClassPathBeanDefinitionScanner(r).scan(\"scanned\");"), "scanned/Scanned.java",
                "package scanned; " + COMPONENT + "public class Scanned " + INITIALIZING + " { public void afterPropertiesSet() { } }"), Map.of(),
                method("scanned.Scanned", "afterPropertiesSet", "()V"), false));
        cases.put("metaImport", new Case(sources("probe/Made.java", made, "probe/MetaA.java", "package probe; @java.lang.annotation.Retention("
                + "java.lang.annotation.RetentionPolicy.RUNTIME) @org.springframework.context.annotation.Import(Made.class) public @interface MetaA { }",
                "probe/EnableX.java", "package probe; @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) @MetaA public @interface EnableX { }",
                "probe/Cfg.java", "package probe; @org.springframework.context.annotation.Configuration @EnableX public class Cfg { }"), Map.of(),
                afterPropertiesSet, false));
        cases.put("servletInitializer", new Case(sources("probe/ServletInit.java", "package probe; public class ServletInit extends "
                + "org.springframework.boot.web.servlet.support.SpringBootServletInitializer { protected org.springframework.boot.builder.SpringApplicationBuilder "
                + "configure(org.springframework.boot.builder.SpringApplicationBuilder b) { return b; } }"), Map.of(),
                method("probe.ServletInit", "configure", "(Lorg/springframework/boot/builder/SpringApplicationBuilder;)Lorg/springframework/boot/builder/SpringApplicationBuilder;"),
                false));
        // Names the code builds: nothing is dead.
        cases.put("groupEntry", new Case(sources("probe/Made.java", made, "probe/Cfg.java", imports.formatted("GroupSel"), "probe/GroupSel.java", """
                package probe;
                import org.springframework.context.annotation.DeferredImportSelector;
                import org.springframework.core.type.AnnotationMetadata;
                public class GroupSel implements DeferredImportSelector {
                    public String[] selectImports(AnnotationMetadata m) { return new String[0]; }
                    public Class<? extends Group> getImportGroup() { return G.class; }
                    public static class G implements DeferredImportSelector.Group {
                        private final java.util.List<Entry> l = new java.util.ArrayList<>();
                        public void process(AnnotationMetadata m, DeferredImportSelector s) { l.add(new Entry(m, GroupSel.class.getPackageName() + ".Made")); }
                        public Iterable<Entry> selectImports() { return l; }
                    }
                }
                """), Map.of(), afterPropertiesSet, true));
        cases.put("setBeanClassName", new Case(sources("probe/Made.java", made, "probe/Cfg.java", imports.formatted("NameReg"), "probe/NameReg.java",
                registrar.formatted("NameReg", "org.springframework.beans.factory.support.GenericBeanDefinition d = "
                        + "new org.springframework.beans.factory.support.GenericBeanDefinition(); d.setBeanClassName(NameReg.class.getPackageName() + \".Made\"); "
                        + "r.registerBeanDefinition(\"made\", d);")), Map.of(), afterPropertiesSet, true));
        cases.put("lookupFindClass", new Case(sources("probe/Loader.java", "package probe; " + COMPONENT + "public class Loader { public Object load() throws Exception { "
                + "return java.lang.invoke.MethodHandles.lookup().findClass(System.getProperty(\"k\")).getDeclaredConstructor().newInstance(); } }"), Map.of(),
                method("probe.Dead", "dead", "()V"), true));
        cases.put("valueClass", new Case(sources("probe/Loader.java", "package probe; " + COMPONENT + "public class Loader { "
                + "@org.springframework.beans.factory.annotation.Value(\"${impl}\") Class<?> impl; "
                + "public Object load() throws Exception { return impl.getDeclaredConstructor().newInstance(); } }"), Map.of(), method("probe.Dead", "dead", "()V"), true));
        cases.put("builderByName", new Case(sources("probe/Loader.java", "package probe; " + COMPONENT + "public class Loader { public Object load() { "
                + "return org.springframework.beans.factory.support.BeanDefinitionBuilder.genericBeanDefinition(System.getProperty(\"k\")); } }"), Map.of(),
                method("probe.Dead", "dead", "()V"), true));
        cases.put("scanBuilt", new Case(sources("probe/Cfg.java", imports.formatted("ScanReg"), "probe/ScanReg.java", registrar.formatted("ScanReg",
                "new org.springframework.context.annotation.ClassPathBeanDefinitionScanner(r).scan(getClass().getPackageName() + \".x\");")), Map.of(),
                method("probe.Dead", "dead", "()V"), true));
        return cases;
    }

    @ParameterizedTest
    @FixtureSource
    void whatSpringOrALibraryMakesIsLiveAndANameTheCodeBuildsMakesNothingDead(Fixture fixture, @TempDir Path dir) throws IOException {
        List<String> wrong = new ArrayList<>();
        for (Map.Entry<String, Case> each : cases(fixture).entrySet()) {
            Case probe = each.getValue();
            try (FixtureScan scan = compiled(fixture, dir.resolve(each.getKey()), probe.sources(), probe.resources())) {
                LiveCode live = LiveCode.of(scan.scan(), LiveCode.active(LiveCode.installed(), Domains.of("spring")));
                if (!live.reaches(probe.live()) || live.all() != probe.all()) {
                    wrong.add(each.getKey() + ": reaches " + live.reaches(probe.live()) + ", all " + live.all());
                }
                if (!probe.all() && live.reaches(method("probe.Dead", "dead", "()V"))) {
                    wrong.add(each.getKey() + ": Dead#dead() reached");
                }
            }
        }
        assertThat(wrong).isEmpty();
    }

    /** {@code sources} compiled against a generation's main libraries, with {@code resources} beside the classes, scanned as an application. */
    static FixtureScan compiled(Fixture fixture, Path dir, Map<String, String> sources, Map<String, String> resources) throws IOException {
        Fixture.SourceSet main = fixture.main();
        Path classes = Files.createDirectories(dir.resolve("classes"));
        String classpath = main.libraries().stream().map(library -> library.path().toString()).collect(Collectors.joining(File.pathSeparator));
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-g", "-parameters", "-proc:none", "-nowarn", "--release",
                Integer.toString(main.release()), "-classpath", classpath));
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = dir.resolve("src").resolve(source.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue());
            args.add(file.toString());
        }
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
        assertThat(status).as(errors.toString(StandardCharsets.UTF_8)).isZero();
        for (Map.Entry<String, String> resource : resources.entrySet()) {
            Path file = classes.resolve(resource.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, resource.getValue());
        }
        Inputs.Builder input = Inputs.builder().application(classes);
        main.libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of("probe-livemech-" + fixture.name() + "-" + dir.getFileName(), input.librariesComplete(true).build());
    }
}
