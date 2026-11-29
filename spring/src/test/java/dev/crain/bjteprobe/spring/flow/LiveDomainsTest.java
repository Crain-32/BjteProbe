package dev.crain.bjteprobe.spring.flow;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.schema.Domains;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * What a library calls by reflection is the library's domain's rule: the mechanisms by which Spring, a library or the
 * JDK runs application code, each case its own application compiled against the generation's main libraries, every
 * generation, text and Java. The shape: {@code Target(Port)} with {@code run() { if (port != null) port.go(); }}; each
 * case reaches {@code new Target(new PX()).run()} only through the mechanism under test. Every scan also holds a bean
 * that must stay ({@code PBean}) and three that must drop ({@code PDead}, {@code PDeadChain}, {@code PDeadMut}).
 *
 * <p>Under {@code ignoreDeadCode} each mechanism keeps the port Spring runs, and {@code Endpoints#bdr()} and
 * {@code #nest()} stay UNKNOWN, not FALSE ×4, where Spring ignores the path; with the setting off the answers don't
 * move. Which port runs, and which path Spring ignores, was checked by running each case in real Spring.
 */
class LiveDomainsTest {
    static final List<String> COMMON_AUTO = List.of("Bean", "Dead", "DeadChain", "DeadMut");

    record Case(String name, Map<String, String> sources, Map<String, String> resources, List<String> autoPorts, List<String> customPorts,
                boolean web, List<String> requests, List<String> jvmArgs, boolean aspectj) {
    }

    static final class B {
        final String name;
        final Map<String, String> sources = new TreeMap<>();
        final Map<String, String> resources = new TreeMap<>();
        final List<String> auto = new ArrayList<>();
        final List<String> custom = new ArrayList<>();
        final List<String> requests = new ArrayList<>();
        final List<String> jvm = new ArrayList<>();
        boolean web;
        boolean aspectj;

        B(String name) {
            this.name = name;
        }

        B src(String path, String text) {
            sources.put(path, text);
            return this;
        }

        B res(String path, String text) {
            resources.put(path, text);
            return this;
        }

        B auto(String... ports) {
            auto.addAll(List.of(ports));
            return this;
        }

        B custom(String... ports) {
            custom.addAll(List.of(ports));
            return this;
        }

        B web(String... reqs) {
            web = true;
            requests.addAll(List.of(reqs));
            return this;
        }

        B jvm(String arg) {
            jvm.add(arg);
            return this;
        }

        B aspectj() {
            aspectj = true;
            return this;
        }

        Case build() {
            return new Case(name, sources, resources, auto, custom, web, requests, jvm, aspectj);
        }
    }

    static final String C = "@org.springframework.stereotype.Component ";
    static final String CFG = "@org.springframework.context.annotation.Configuration ";
    static final String IB = "implements org.springframework.beans.factory.InitializingBean";
    static final String CLR = "implements org.springframework.boot.CommandLineRunner";
    static final String RC = "@org.springframework.web.bind.annotation.RestController ";
    static final String POST = "@org.springframework.web.bind.annotation.PostMapping";
    static final String GET = "@org.springframework.web.bind.annotation.GetMapping";
    static final String BODY = "@org.springframework.web.bind.annotation.RequestBody ";

    static String ib(String pkg, String cls, String annotations, String call) {
        return "package " + pkg + "; " + annotations + " public class " + cls + " " + IB + " { public void afterPropertiesSet() { " + call + "; } }";
    }

    static String dto(String cls, String mk) {
        return "package probe; public class " + cls + " { private String v; public String getV() { return v; } public void setV(String v) { Mk." + mk + "(); this.v = v; } }";
    }

    static String selfPort(String cls, String extraImplements, String body) {
        return "package probe; public class " + cls + " implements Port" + extraImplements + " { public void go() { Ran.ran(\"" + cls.substring(1)
                + "\"); } " + body + " }";
    }

    static List<Case> cases(Fixture fixture) {
        int boot = fixture.bootMajor();
        String ns = boot == 2 ? "javax" : "jakarta";
        List<Case> cases = new ArrayList<>();

        // ---- Web: what Jackson, the binder and the validator call on objects they make.
        cases.add(new B("jsonSetter").auto("JsonSetter")
                .src("probe/JsCtl.java", "package probe; " + RC + "public class JsCtl { " + POST + "(\"/js\") public int js(" + BODY + "JDto d) { return 1; } }")
                .src("probe/JDto.java", "package probe; public class JDto { private String name; public JDto() { } public String getName() { return name; } "
                        + "public void setName(String n) { Mk.jsonSetter(); name = n; } }")
                .web("POST /js {\"name\":\"a\"}").build());
        cases.add(new B("jsonGetter").auto("JsonGetter")
                .src("probe/JgCtl.java", "package probe; " + RC + "public class JgCtl { " + POST + "(\"/jg\") public JGDto jg(" + BODY + "JGDto d) { return d; } }")
                .src("probe/JGDto.java", "package probe; public class JGDto { public String name; public String getLabel() { Mk.jsonGetter(); return \"l\"; } }")
                .web("POST /jg {\"name\":\"a\"}").build());
        cases.add(new B("recordAccessor").auto("RecordAccessor")
                .src("probe/RaCtl.java", "package probe; " + RC + "public class RaCtl { " + POST + "(\"/ra\") public RDto ra(" + BODY + "RDto r) { return r; } }")
                .src("probe/RDto.java", "package probe; public record RDto(String name) { public String name() { Mk.recordAccessor(); return name; } }")
                .web("POST /ra {\"name\":\"a\"}").build());
        cases.add(new B("formSetter").auto("FormSetter")
                .src("probe/FsCtl.java", "package probe; " + RC + "public class FsCtl { " + GET + "(\"/fs\") public int fs(FForm f) { return 1; } }")
                .src("probe/FForm.java", "package probe; public class FForm { private String name; public String getName() { return name; } "
                        + "public void setName(String n) { Mk.formSetter(); name = n; } }")
                .web("GET /fs?name=a").build());
        cases.add(new B("listBody").auto("ListBody")
                .src("probe/LbCtl.java", "package probe; " + RC + "public class LbCtl { " + POST + "(\"/lb\") public int lb(" + BODY
                        + "java.util.List<LDto> l) { return l.size(); } }")
                .src("probe/LDto.java", "package probe; public class LDto { public LDto() { Mk.listBody(); } }")
                .web("POST /lb [{}]").build());
        cases.add(new B("jsonNested").auto("JsonNested")
                .src("probe/JnCtl.java", "package probe; " + RC + "public class JnCtl { " + POST + "(\"/jn\") public int jn(" + BODY + "JOuter o) { return 1; } }")
                .src("probe/JOuter.java", "package probe; public class JOuter { public JInner inner; }")
                .src("probe/JInner.java", "package probe; public class JInner { private String v; public String getV() { return v; } "
                        + "public void setV(String v) { Mk.jsonNested(); this.v = v; } }")
                .web("POST /jn {\"inner\":{\"v\":\"a\"}}").build());
        String constraint = "package probe; @NS.validation.Constraint(validatedBy = %sV.class) @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) "
                + "@java.lang.annotation.Target({java.lang.annotation.ElementType.FIELD, java.lang.annotation.ElementType.TYPE_USE, java.lang.annotation.ElementType.PARAMETER}) "
                + "public @interface %sCheck { String message() default \"bad\"; Class<?>[] groups() default {}; Class<? extends NS.validation.Payload>[] payload() default {}; }";
        String validator = "package probe; public class %sV implements NS.validation.ConstraintValidator<%sCheck, String> { "
                + "public boolean isValid(String v, NS.validation.ConstraintValidatorContext c) { Mk.%s(); return true; } }";
        cases.add(new B("fieldConstraint").auto("FieldConstraint")
                .src("probe/FcCheck.java", constraint.formatted("Fc", "Fc").replace("NS", ns))
                .src("probe/FcV.java", validator.formatted("Fc", "Fc", "fieldConstraint").replace("NS", ns))
                .src("probe/FcDto.java", "package probe; public class FcDto { @FcCheck public String name; }")
                .src("probe/FcCtl.java", "package probe; " + RC + "public class FcCtl { " + POST + "(\"/fc\") public int fc(@NS.validation.Valid ".replace("NS", ns)
                        + BODY + "FcDto d) { return 1; } }")
                .web("POST /fc {\"name\":\"a\"}").build());
        String codec = boot == 4
                ? "package probe; @org.springframework.boot.jackson.JacksonComponent public class Codec { public static class Ser extends tools.jackson.databind.ValueSerializer<CDto> { "
                + "public void serialize(CDto v, tools.jackson.core.JsonGenerator g, tools.jackson.databind.SerializationContext c) { Mk.jsonComponentInner(); g.writeString(\"x\"); } } }"
                : "package probe; @org.springframework.boot.jackson.JsonComponent public class Codec { public static class Ser extends com.fasterxml.jackson.databind.JsonSerializer<CDto> { "
                + "public void serialize(CDto v, com.fasterxml.jackson.core.JsonGenerator g, com.fasterxml.jackson.databind.SerializerProvider p) throws java.io.IOException "
                + "{ Mk.jsonComponentInner(); g.writeString(\"x\"); } } }";
        cases.add(new B("jsonComponentInner").auto("JsonComponentInner")
                .src("probe/Codec.java", codec)
                .src("probe/CDto.java", "package probe; public class CDto { public String name = \"n\"; }")
                .src("probe/JcCtl.java", "package probe; " + RC + "public class JcCtl { " + GET + "(\"/jc\") public CDto jc() { return new CDto(); } }")
                .web("GET /jc").build());

        // ---- Non-web: the Boot binder, validation, beans made without a literal, config classes no one names.
        cases.add(new B("propsNested").auto("PropsNested")
                .src("probe/NProps.java", "package probe; @org.springframework.boot.context.properties.ConfigurationProperties(\"np\") public class NProps { "
                        + "private NInner inner; public NInner getInner() { return inner; } public void setInner(NInner i) { inner = i; } }")
                .src("probe/NInner.java", "package probe; public class NInner { private String x; public String getX() { return x; } "
                        + "public void setX(String x) { Mk.propsNested(); this.x = x; } }")
                .src("probe/NCfg.java", "package probe; " + CFG + "@org.springframework.boot.context.properties.EnableConfigurationProperties(NProps.class) public class NCfg { }")
                .res("application.properties", "np.inner.x=1\n").build());
        cases.add(new B("propsScan").auto("PropsScan")
                .src("probe/props/SProps.java", "package probe.props; @org.springframework.boot.context.properties.ConfigurationProperties(\"ps\") public class SProps { "
                        + "private String name; public String getName() { return name; } public void setName(String n) { probe.Mk.propsScan(); name = n; } }")
                .src("probe/PsCfg.java", "package probe; " + CFG + "@org.springframework.boot.context.properties.ConfigurationPropertiesScan(\"probe.props\") public class PsCfg { }")
                .res("application.properties", "ps.name=a\n").build());
        cases.add(new B("typeUseConstraint").auto("TypeUseConstraint")
                .src("probe/TuCheck.java", constraint.formatted("Tu", "Tu").replace("NS", ns))
                .src("probe/TuV.java", validator.formatted("Tu", "Tu", "typeUseConstraint").replace("NS", ns))
                .src("probe/TuSvc.java", "package probe; " + C + "@org.springframework.validation.annotation.Validated public class TuSvc { "
                        + "public void take(java.util.List<@TuCheck String> xs) { } }")
                .src("probe/TuRun.java", "package probe; " + C + "public class TuRun " + CLR + " { private final TuSvc s; public TuRun(TuSvc s) { this.s = s; } "
                        + "public void run(String... a) { s.take(java.util.List.of(\"a\")); } }").build());
        cases.add(new B("lambdaDefault").auto("LambdaDefault")
                .src("probe/Hook.java", "package probe; public interface Hook extends org.springframework.beans.factory.SmartInitializingSingleton { void fire(); "
                        + "default void afterSingletonsInstantiated() { Mk.lambdaDefault(); } }")
                .src("probe/HookCfg.java", "package probe; " + CFG + "public class HookCfg { @org.springframework.context.annotation.Bean "
                        + "public org.springframework.beans.factory.SmartInitializingSingleton hook() { Hook h = () -> { }; return h; } }").build());
        cases.add(new B("ctorRef").custom("PCtorRef")
                .src("probe/PCtorRef.java", selfPort("PCtorRef", ", org.springframework.beans.factory.InitializingBean",
                        "public void afterPropertiesSet() { new Target(new PCtorRef()).run(); }"))
                .src("probe/CrReg.java", "package probe; public class CrReg implements org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor { "
                        + "public void postProcessBeanDefinitionRegistry(org.springframework.beans.factory.support.BeanDefinitionRegistry r) { "
                        + "r.registerBeanDefinition(\"pCtorRef\", org.springframework.beans.factory.support.BeanDefinitionBuilder.genericBeanDefinition(Port.class, PCtorRef::new).getBeanDefinition()); } "
                        + "public void postProcessBeanFactory(org.springframework.beans.factory.config.ConfigurableListableBeanFactory f) { } }")
                .src("probe/CrCfg.java", "package probe; " + CFG + "public class CrCfg { @org.springframework.context.annotation.Bean "
                        + "public static org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor crReg() { return new CrReg(); } }").build());
        cases.add(new B("nestedConfig").auto("NestedConfig")
                .src("other/OCfg.java", "package other; " + CFG + "public class OCfg { " + CFG + "public static class Inner " + IB
                        + " { public void afterPropertiesSet() { probe.Mk.nestedConfig(); } } }")
                .src("probe/ImpCfg.java", "package probe; " + CFG + "@org.springframework.context.annotation.Import(other.OCfg.class) public class ImpCfg { }").build());
        cases.add(new B("importedScan").auto("ImportedScan")
                .src("other2/ScanCfg.java", "package other2; " + CFG + "@org.springframework.context.annotation.ComponentScan public class ScanCfg { }")
                .src("other2/Comp2.java", ib("other2", "Comp2", C, "probe.Mk.importedScan()"))
                .src("probe/Imp2Cfg.java", "package probe; " + CFG + "@org.springframework.context.annotation.Import(other2.ScanCfg.class) public class Imp2Cfg { }").build());
        cases.add(new B("scanBaseClasses").auto("ScanBaseClasses")
                .src("other3/Marker.java", "package other3; public class Marker { }")
                .src("other3/Comp3.java", ib("other3", "Comp3", C, "probe.Mk.scanBaseClasses()"))
                .src("probe/Sc3Cfg.java", "package probe; " + CFG + "@org.springframework.context.annotation.ComponentScan(basePackageClasses = other3.Marker.class) public class Sc3Cfg { }").build());
        cases.add(new B("scanString").auto("ScanString")
                .src("other4/Comp4.java", ib("other4", "Comp4", C, "probe.Mk.scanString()"))
                .src("probe/Sc4Cfg.java", "package probe; " + CFG + "@org.springframework.context.annotation.ComponentScan(\"other4\") public class Sc4Cfg { }").build());
        if (boot != 2) {
            cases.add(new B("customFactories").custom("PCustomFactories")
                    .src("probe/PCustomFactories.java", selfPort("PCustomFactories", "", ""))
                    .src("probe/Fire.java", "package probe; public interface Fire { void fire(); }")
                    .src("probe/FCustom.java", "package probe; public class FCustom implements Fire { public void fire() { new Target(new PCustomFactories()).run(); } }")
                    .src("probe/CfRun.java", "package probe; " + C + "public class CfRun " + CLR + " { public void run(String... a) { "
                            + "for (Fire f : org.springframework.core.io.support.SpringFactoriesLoader.forResourceLocation(\"META-INF/probe.factories\").load(Fire.class)) "
                            + "{ f.fire(); } } }")
                    .res("META-INF/probe.factories", "probe.Fire=probe.FCustom\n").build());
        }
        cases.add(new B("configImport").auto("ConfigImport")
                .src("other5/Src5.java", ib("other5", "Src5", CFG, "probe.Mk.configImport()"))
                .res("application.properties", "spring.config.import=classpath:extra.conf[.properties]\n")
                .res("extra.conf", "spring.main.sources=other5.Src5\n").build());
        cases.add(new B("springHandlers").auto("SpringHandlers")
                .src("probe/NsHandler.java", "package probe; public class NsHandler extends org.springframework.beans.factory.xml.NamespaceHandlerSupport { "
                        + "public void init() { Mk.springHandlers(); registerBeanDefinitionParser(\"thing\", new ThingParser()); } }")
                .src("probe/ThingParser.java", "package probe; public class ThingParser implements org.springframework.beans.factory.xml.BeanDefinitionParser { "
                        + "public org.springframework.beans.factory.config.BeanDefinition parse(org.w3c.dom.Element e, org.springframework.beans.factory.xml.ParserContext c) "
                        + "{ return null; } }")
                .src("probe/NsCfg.java", "package probe; " + CFG + "@org.springframework.context.annotation.ImportResource(\"classpath:nsx-beans.xml\") public class NsCfg { }")
                .res("META-INF/spring.handlers", "http\\://nsx.test/schema=probe.NsHandler\n")
                .res("META-INF/spring.schemas", "http\\://nsx.test/schema/thing.xsd=nsx/thing.xsd\n")
                .res("nsx/thing.xsd", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <xsd:schema xmlns="http://nsx.test/schema" xmlns:xsd="http://www.w3.org/2001/XMLSchema" targetNamespace="http://nsx.test/schema" elementFormDefault="qualified">
                          <xsd:element name="thing"><xsd:complexType/></xsd:element>
                        </xsd:schema>
                        """)
                .res("nsx-beans.xml", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <beans xmlns="http://www.springframework.org/schema/beans" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xmlns:nx="http://nsx.test/schema"
                          xsi:schemaLocation="http://www.springframework.org/schema/beans https://www.springframework.org/schema/beans/spring-beans.xsd http://nsx.test/schema http://nsx.test/schema/thing.xsd">
                          <nx:thing/>
                        </beans>
                        """).build());
        String loader = "package probe; " + C + "public class ULoad " + CLR + " { public void run(String... a) throws Exception { "
                + "String n = ULoad.class.getPackageName() + \".P%s\"; %s } }";
        String fire = "public static void fire() { new Target(new P%s()).run(); }";
        cases.add(new B("urlLoader").custom("PUrlLoader")
                .src("probe/PUrlLoader.java", selfPort("PUrlLoader", "", fire.formatted("UrlLoader")))
                .src("probe/ULoad.java", loader.formatted("UrlLoader", "java.net.URLClassLoader l = new java.net.URLClassLoader(new java.net.URL[0], ULoad.class.getClassLoader()); "
                        + "l.loadClass(n).getMethod(\"fire\").invoke(null);")).build());
        cases.add(new B("classLoader").custom("PClassLoader")
                .src("probe/PClassLoader.java", selfPort("PClassLoader", "", fire.formatted("ClassLoader")))
                .src("probe/ULoad.java", loader.formatted("ClassLoader", "ClassLoader l = ULoad.class.getClassLoader(); "
                        + "l.loadClass(n).getMethod(\"fire\").invoke(null);")).build());
        cases.add(new B("forName3").custom("PForName3")
                .src("probe/PForName3.java", selfPort("PForName3", "", fire.formatted("ForName3")))
                .src("probe/ULoad.java", loader.formatted("ForName3", "Class.forName(n, true, ULoad.class.getClassLoader()).getMethod(\"fire\").invoke(null);")).build());
        cases.add(new B("forNameProp").custom("PForNameProp")
                .src("probe/PForNameProp.java", selfPort("PForNameProp", "", fire.formatted("ForNameProp")))
                .src("probe/ULoad.java", "package probe; " + C + "public class ULoad " + CLR + " { public void run(String... a) throws Exception { "
                        + "Class.forName(System.getProperty(\"probe.impl\")).getMethod(\"fire\").invoke(null); } }")
                .jvm("-Dprobe.impl=probe.PForNameProp").build());
        cases.add(new B("beanDefReaderUtils").custom("PBdr")
                .src("probe/PBdr.java", selfPort("PBdr", ", org.springframework.beans.factory.InitializingBean", "public void afterPropertiesSet() { new Target(new PBdr()).run(); }"))
                .src("probe/BdrReg.java", "package probe; public class BdrReg implements org.springframework.context.annotation.ImportBeanDefinitionRegistrar { "
                        + "public void registerBeanDefinitions(org.springframework.core.type.AnnotationMetadata m, org.springframework.beans.factory.support.BeanDefinitionRegistry r) { "
                        + "try { r.registerBeanDefinition(\"bdr\", org.springframework.beans.factory.support.BeanDefinitionReaderUtils.createBeanDefinition(null, "
                        + "BdrReg.class.getPackageName() + \".PBdr\", null)); } catch (ClassNotFoundException e) { throw new IllegalStateException(e); } } }")
                .src("probe/BdrCfg.java", "package probe; " + CFG + "@org.springframework.context.annotation.Import(BdrReg.class) public class BdrCfg { }").build());
        cases.add(new B("autoConfig").auto("FactoriesAutoConfig", "ImportsAutoConfig")
                .src("other6/FacAc.java", ib("other6", "FacAc", CFG, "probe.Mk.factoriesAutoConfig()"))
                .src("other7/ImpAc.java", ib("other7", "ImpAc", CFG, "probe.Mk.importsAutoConfig()"))
                .res("META-INF/spring.factories", "org.springframework.boot.autoconfigure.EnableAutoConfiguration=other6.FacAc\n")
                .res("META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports", "other7.ImpAc\n").build());
        cases.add(new B("aspect").auto("Aspect").aspectj()
                .src("probe/Asp.java", "package probe; @org.aspectj.lang.annotation.Aspect " + C + "public class Asp { "
                        + "@org.aspectj.lang.annotation.Before(\"execution(* probe.ASvc.work(..))\") public void before() { Mk.aspect(); } }")
                .src("probe/ASvc.java", "package probe; " + C + "public class ASvc { public void work() { } }")
                .src("probe/ACfg.java", "package probe; " + CFG + "@org.springframework.context.annotation.EnableAspectJAutoProxy public class ACfg { }")
                .src("probe/ARun.java", "package probe; " + C + "public class ARun " + CLR + " { private final ASvc s; public ARun(ASvc s) { this.s = s; } "
                        + "public void run(String... a) { s.work(); } }").build());
        cases.add(new B("controls").auto("FactoryBean", "Lookup", "SchedBeanObj", "DefaultListener")
                .src("probe/FbThing.java", "package probe; public class FbThing { }")
                .src("probe/FbFactory.java", "package probe; " + C + "public class FbFactory implements org.springframework.beans.factory.FactoryBean<FbThing> { "
                        + "public FbThing getObject() { Mk.factoryBean(); return new FbThing(); } public Class<?> getObjectType() { return FbThing.class; } }")
                .src("probe/FbUser.java", "package probe; " + C + "public class FbUser { public FbUser(FbThing t) { } }")
                .src("probe/LProto.java", "package probe; " + C + "@org.springframework.context.annotation.Scope(\"prototype\") public class LProto { public void hi() { Mk.lookup(); } }")
                .src("probe/LDesk.java", "package probe; " + C + "public abstract class LDesk " + CLR + " { @org.springframework.beans.factory.annotation.Lookup "
                        + "public abstract LProto proto(); public void run(String... a) { proto().hi(); } }")
                .src("probe/SchCfg.java", "package probe; " + CFG + "@org.springframework.scheduling.annotation.EnableScheduling public class SchCfg { "
                        + "@org.springframework.context.annotation.Bean public Object ticker() { return new Ticker(); } }")
                .src("probe/Ticker.java", "package probe; public class Ticker { @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 100) public void tick() { Mk.schedBeanObj(); } }")
                .src("probe/Lis.java", "package probe; public interface Lis { @org.springframework.context.event.EventListener(org.springframework.context.event.ContextRefreshedEvent.class) "
                        + "default void on() { Mk.defaultListener(); } }")
                .src("probe/LisBean.java", "package probe; " + C + "public class LisBean implements Lis { }").build());

        // ---- Should stay dead (Spring never runs them), or imprecisions.
        cases.add(new B("deadClinit").auto("DeadClinit", "DeadClinitHelper")
                .src("probe/DeadHolder.java", "package probe; public class DeadHolder { static { Mk.deadClinit(); } }")
                .src("probe/DeadHolder2.java", "package probe; public class DeadHolder2 { static { helper(); } static void helper() { Mk.deadClinitHelper(); } }").build());
        cases.add(new B("deadLiteral").custom("PDeadLit")
                .src("probe/PDeadLit.java", selfPort("PDeadLit", "", "public static void fire() { new Target(new PDeadLit()).run(); }"))
                .src("probe/DL.java", "package probe; public class DL { static Object dead() { return PDeadLit.class; } }").build());
        cases.add(new B("liveLiteral").custom("PLiveLit")
                .src("probe/PLiveLit.java", selfPort("PLiveLit", "", "public static void fire() { new Target(new PLiveLit()).run(); }"))
                .src("probe/LogBean.java", ib("probe", "LogBean", C, "System.out.println(\"see \" + PLiveLit.class.getSimpleName())")).build());
        cases.add(new B("conditionsOff").auto("ProfileOff", "CondOff")
                .src("probe/PrOff.java", ib("probe", "PrOff", C + "@org.springframework.context.annotation.Profile(\"never\")", "Mk.profileOff()"))
                .src("probe/CoOff.java", ib("probe", "CoOff", C + "@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(\"probe.never\")", "Mk.condOff()")).build());

        // ---- The library domains' other rules.
        cases.add(new B("jsonCreator").auto("JsonCreator")
                .src("probe/JcrCtl.java", "package probe; " + RC + "public class JcrCtl { " + POST + "(\"/jcr\") public int jcr(" + BODY + "JcrDto d) { return 1; } }")
                .src("probe/JcrDto.java", "package probe; public class JcrDto { private JcrDto() { } "
                        + "@com.fasterxml.jackson.annotation.JsonCreator public static JcrDto of(@com.fasterxml.jackson.annotation.JsonProperty(\"name\") String n) "
                        + "{ Mk.jsonCreator(); return new JcrDto(); } }")
                .web("POST /jcr {\"name\":\"a\"}").build());
        cases.add(new B("genericSuperclass").auto("GenericSuperclass")
                .src("probe/GsCtl.java", "package probe; " + RC + "public class GsCtl { " + POST + "(\"/gs\") public int gs(" + BODY + "GsPage p) { return 1; } }")
                .src("probe/GsBase.java", "package probe; public class GsBase<T> { private java.util.List<T> items; public java.util.List<T> getItems() { return items; } "
                        + "public void setItems(java.util.List<T> i) { items = i; } }")
                .src("probe/GsPage.java", "package probe; public class GsPage extends GsBase<GsItem> { }")
                .src("probe/GsItem.java", "package probe; public class GsItem { public void setV(String v) { Mk.genericSuperclass(); } }")
                .web("POST /gs {\"items\":[{\"v\":\"a\"}]}").build());
        cases.add(new B("adviceBody").auto("AdviceBody")
                .src("probe/AbCtl.java", "package probe; " + RC + "public class AbCtl { " + GET + "(\"/ab\") public int ab() { throw new IllegalStateException(); } }")
                .src("probe/AbAdvice.java", "package probe; @org.springframework.web.bind.annotation.RestControllerAdvice public class AbAdvice { "
                        + "@org.springframework.web.bind.annotation.ExceptionHandler(IllegalStateException.class) public AbErr on(IllegalStateException e) { return AbErr.make(); } }")
                .src("probe/AbErr.java", "package probe; public class AbErr { static AbErr make() { return new AbErr(); } public String getCode() { Mk.adviceBody(); return \"c\"; } }")
                .web("GET /ab").build());
        cases.add(new B("propsBeanMethod").auto("PropsBeanMethod")
                .src("probe/PbProps.java", "package probe; public class PbProps { private PbInner inner; public PbInner getInner() { return inner; } "
                        + "public void setInner(PbInner i) { inner = i; } }")
                .src("probe/PbInner.java", "package probe; public class PbInner { public void setX(String x) { Mk.propsBeanMethod(); } }")
                .src("probe/PbCfg.java", "package probe; " + CFG + "public class PbCfg { @org.springframework.context.annotation.Bean "
                        + "@org.springframework.boot.context.properties.ConfigurationProperties(\"pb\") public PbProps pb() { return new PbProps(); } }")
                .res("application.properties", "pb.inner.x=1\n").build());
        cases.add(new B("assertTrueGetter").auto("AssertTrueGetter")
                .src("probe/AtDto.java", "package probe; public class AtDto { public String name; @NS.validation.constraints.AssertTrue public boolean isConsistent() { "
                        .replace("NS", ns) + "Mk.assertTrueGetter(); return true; } }")
                .src("probe/AtCtl.java", "package probe; " + RC + "public class AtCtl { " + POST + "(\"/at\") public int at(@NS.validation.Valid ".replace("NS", ns)
                        + BODY + "AtDto d) { return 1; } }")
                .web("POST /at {\"name\":\"a\"}").build());

        // ---- Subtler shapes of the library domains, each checked against real Spring: some a simpler rule would drop,
        // some it would keep.
        String db = boot == 4 ? "tools.jackson.databind" : "com.fasterxml.jackson.databind";
        String ja = "com.fasterxml.jackson.annotation";
        // ---- sanity (expected covered)
        String constraint2 = "package probe; @NS.validation.Constraint(validatedBy = %sV.class) @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) "
                + "@java.lang.annotation.Target({java.lang.annotation.ElementType.FIELD, java.lang.annotation.ElementType.TYPE_USE, java.lang.annotation.ElementType.PARAMETER}) "
                + "public @interface %sCheck { String message() default \"bad\"; Class<?>[] groups() default {}; Class<? extends NS.validation.Payload>[] payload() default {}; }";
        String validator2 = "package probe; public class %sV implements NS.validation.ConstraintValidator<%sCheck, String> { "
                + "public boolean isValid(String v, NS.validation.ConstraintValidatorContext c) { Mk.%s(); return true; } }";
        cases.add(new B("sanityWeb").auto("MapValue", "OptionalBody", "AnySetter", "InheritedSetter", "GenericPage", "Builder", "Cascade", "ArrayBody", "DtoHelper")
                .src("probe/SwCtl.java", "package probe; " + RC + "public class SwCtl { "
                        + POST + "(\"/mv\") public int mv(" + BODY + "java.util.Map<String, MvDto> m) { return m.size(); } "
                        + POST + "(\"/op\") public int op(" + BODY + "java.util.Optional<OpDto> o) { return 1; } "
                        + POST + "(\"/any\") public int any(" + BODY + "AnDto a) { return 1; } "
                        + POST + "(\"/inh\") public int inh(" + BODY + "InDto a) { return 1; } "
                        + POST + "(\"/pg\") public int pg(" + BODY + "PgPage<PgItem> p) { return 1; } "
                        + POST + "(\"/bld\") public int bld(" + BODY + "BlDto b) { return 1; } "
                        + POST + "(\"/cas\") public int cas(@NS.validation.Valid ".replace("NS", ns) + BODY + "CaDto c) { return 1; } "
                        + POST + "(\"/arr\") public int arr(" + BODY + "ArDto[] a) { return a.length; } }")
                .src("probe/MvDto.java", "package probe; public class MvDto { private String v; public String getV() { return v; } public void setV(String v) { Mk.mapValue(); this.v = v; } "
                        + "public void helper() { Mk.dtoHelper(); } }")
                .src("probe/OpDto.java", dto("OpDto", "optionalBody"))
                .src("probe/AnDto.java", "package probe; public class AnDto { @" + ja + ".JsonAnySetter public void put(String k, Object v) { Mk.anySetter(); } }")
                .src("probe/InBase.java", dto("InBase", "inheritedSetter"))
                .src("probe/InDto.java", "package probe; public class InDto extends InBase { }")
                .src("probe/PgPage.java", "package probe; public class PgPage<T> { private java.util.List<T> items; public java.util.List<T> getItems() { return items; } "
                        + "public void setItems(java.util.List<T> i) { items = i; } }")
                .src("probe/PgItem.java", dto("PgItem", "genericPage"))
                .src("probe/BlDto.java", "package probe; @" + db + ".annotation.JsonDeserialize(builder = BlDto.Bld.class) public class BlDto { final String v; BlDto(String v) { this.v = v; } "
                        + "@" + db + ".annotation.JsonPOJOBuilder(withPrefix = \"with\") public static class Bld { String v; public Bld withV(String v) { Mk.builder(); this.v = v; return this; } "
                        + "public BlDto build() { return new BlDto(v); } } }")
                .src("probe/CaCheck.java", constraint2.formatted("Ca", "Ca").replace("NS", ns))
                .src("probe/CaV.java", validator2.formatted("Ca", "Ca", "cascade").replace("NS", ns))
                .src("probe/CaInner.java", "package probe; public class CaInner { @CaCheck public String v; }")
                .src("probe/CaDto.java", "package probe; public class CaDto { @NS.validation.Valid public CaInner inner; }".replace("NS", ns))
                .src("probe/ArDto.java", dto("ArDto", "arrayBody"))
                .web("POST /mv {\"a\":{\"v\":\"x\"}}", "POST /op {\"v\":\"x\"}", "POST /any {\"zz\":1}", "POST /inh {\"v\":\"x\"}", "POST /pg {\"items\":[{\"v\":\"x\"}]}",
                        "POST /bld {\"v\":\"x\"}", "POST /cas {\"inner\":{\"v\":\"x\"}}", "POST /arr [{\"v\":\"x\"}]").build());
        String bootCb = boot == 2 ? "@org.springframework.boot.context.properties.ConstructorBinding " : "";
        cases.add(new B("sanityProps").auto("PropsRecordList", "PropsMap")
                .src("probe/SrProps.java", "package probe; " + bootCb + "@org.springframework.boot.context.properties.ConfigurationProperties(\"sr\") public record SrProps(java.util.List<SrInner> items) { }")
                .src("probe/SrInner.java", "package probe; public record SrInner(String v) { public SrInner { Mk.propsRecordList(); } }")
                .src("probe/SmProps.java", "package probe; @org.springframework.boot.context.properties.ConfigurationProperties(\"sm\") public class SmProps { "
                        + "private java.util.Map<String, SmInner> m = new java.util.HashMap<>(); public java.util.Map<String, SmInner> getM() { return m; } public void setM(java.util.Map<String, SmInner> m) { this.m = m; } }")
                .src("probe/SmInner.java", dto("SmInner", "propsMap"))
                .src("probe/SpCfg.java", "package probe; " + CFG + "@org.springframework.boot.context.properties.EnableConfigurationProperties({SrProps.class, SmProps.class}) public class SpCfg { }")
                .res("application.properties", "sr.items[0].v=a\nsm.m.k.v=a\n").build());

        // ---- generic handler signatures
        cases.add(new B("genericBase").auto("GenericBase")
                .src("probe/GbBase.java", "package probe; public abstract class GbBase<T> { " + POST + "(\"/gb\") public int gb(" + BODY + "T t) { return 1; } }")
                .src("probe/GbCtl.java", "package probe; " + RC + "public class GbCtl extends GbBase<GbDto> { }")
                .src("probe/GbDto.java", dto("GbDto", "genericBase"))
                .web("POST /gb {\"v\":\"x\"}").build());
        cases.add(new B("genericIface").auto("GenericIface")
                .src("probe/GiApi.java", "package probe; public interface GiApi<T> { " + POST + "(\"/gi\") int gi(" + BODY + "T t); }")
                .src("probe/GiCtl.java", "package probe; " + RC + "public class GiCtl implements GiApi<GiDto> { public int gi(GiDto t) { return 1; } }")
                .src("probe/GiDto.java", dto("GiDto", "genericIface"))
                .web("POST /gi {\"v\":\"x\"}").build());

        // ---- Jackson: polymorphism, map keys, collections
        cases.add(new B("polyIdClass").auto("PolyIdClass")
                .src("probe/PiCtl.java", "package probe; " + RC + "public class PiCtl { " + POST + "(\"/pi\") public int pi(" + BODY + "PiDto d) { return 1; } }")
                .src("probe/PiDto.java", "package probe; public class PiDto { public PiAnimal pet; }")
                .src("probe/PiAnimal.java", "package probe; @" + ja + ".JsonTypeInfo(use = " + ja + ".JsonTypeInfo.Id.CLASS) public abstract class PiAnimal { }")
                .src("probe/PiCat.java", "package probe; public class PiCat extends PiAnimal { private String v; public String getV() { return v; } public void setV(String v) { Mk.polyIdClass(); this.v = v; } }")
                .web("POST /pi {\"pet\":{\"@class\":\"probe.PiCat\",\"v\":\"a\"}}").build());
        cases.add(new B("polySubtypes").auto("PolyEmptyBase", "PolyAbsBase")
                .src("probe/PsCtl.java", "package probe; " + RC + "public class PsCtl { " + POST + "(\"/pe\") public int pe(" + BODY + "PeDto d) { return 1; } "
                        + POST + "(\"/pa\") public int pa(" + BODY + "PaDto d) { return 1; } }")
                .src("probe/PeDto.java", "package probe; public class PeDto { public PeAnimal pet; }")
                .src("probe/PeAnimal.java", "package probe; @" + ja + ".JsonTypeInfo(use = " + ja + ".JsonTypeInfo.Id.NAME, property = \"t\") @" + ja
                        + ".JsonSubTypes({@" + ja + ".JsonSubTypes.Type(value = PeCat.class, name = \"cat\")}) public interface PeAnimal { }")
                .src("probe/PeCat.java", "package probe; public class PeCat implements PeAnimal { private String v; public String getV() { return v; } public void setV(String v) { Mk.polyEmptyBase(); this.v = v; } }")
                .src("probe/PaDto.java", "package probe; public class PaDto { public PaAnimal pet; }")
                .src("probe/PaAnimal.java", "package probe; @" + ja + ".JsonTypeInfo(use = " + ja + ".JsonTypeInfo.Id.NAME, property = \"t\") @" + ja
                        + ".JsonSubTypes({@" + ja + ".JsonSubTypes.Type(value = PaCat.class, name = \"cat\")}) public abstract class PaAnimal { }")
                .src("probe/PaCat.java", "package probe; public class PaCat extends PaAnimal { private String v; public String getV() { return v; } public void setV(String v) { Mk.polyAbsBase(); this.v = v; } }")
                .web("POST /pe {\"pet\":{\"t\":\"cat\",\"v\":\"a\"}}", "POST /pa {\"pet\":{\"t\":\"cat\",\"v\":\"a\"}}").build());
        cases.add(new B("mapKeyToString").auto("MapKeyToString")
                .src("probe/MkCtl.java", "package probe; " + RC + "public class MkCtl { " + POST + "(\"/mk\") public java.util.Map<MkKey, String> mk(" + BODY
                        + "java.util.Map<MkKey, String> m) { return m; } }")
                .src("probe/MkKey.java", "package probe; public class MkKey { final String s; public MkKey(String s) { this.s = s; } public String toString() { Mk.mapKeyToString(); return s; } }")
                .web("POST /mk {\"a\":\"b\"}").build());
        cases.add(new B("customCollection").auto("CollAdd", "CollElem")
                .src("probe/CoCtl.java", "package probe; " + RC + "public class CoCtl { " + POST + "(\"/co\") public int co(" + BODY + "CoDto d) { return 1; } }")
                .src("probe/CoDto.java", "package probe; public class CoDto { public CoList items; }")
                .src("probe/CoList.java", "package probe; public class CoList extends java.util.ArrayList<CoItem> { public CoList() { } public boolean add(CoItem e) { Mk.collAdd(); return super.add(e); } }")
                .src("probe/CoItem.java", dto("CoItem", "collElem"))
                .web("POST /co {\"items\":[{\"v\":\"x\"}]}").build());

        // ---- Object methods a library calls on a library-made object
        cases.add(new B("objectMethods").auto("ConcatToString", "ValueOfToString", "HashSetHash")
                .src("probe/OmCtl.java", "package probe; " + RC + "public class OmCtl { "
                        + POST + "(\"/cc\") public String cc(" + BODY + "CtDto d) { return \"got \" + d; } "
                        + POST + "(\"/vo\") public String vo(" + BODY + "VoDto d) { return String.valueOf(d); } "
                        + POST + "(\"/hs\") public int hs(" + BODY + "HsDto d) { java.util.Set<HsDto> s = new java.util.HashSet<>(); s.add(d); return s.size(); } }")
                .src("probe/CtDto.java", "package probe; public class CtDto { public String v; public String toString() { Mk.concatToString(); return \"c\"; } }")
                .src("probe/VoDto.java", "package probe; public class VoDto { public String v; public String toString() { Mk.valueOfToString(); return \"v\"; } }")
                .src("probe/HsDto.java", "package probe; public class HsDto { public String v; public int hashCode() { Mk.hashSetHash(); return 1; } }")
                .web("POST /cc {\"v\":\"x\"}", "POST /vo {\"v\":\"x\"}", "POST /hs {\"v\":\"x\"}").build());

        // ---- SpEL calls a method of a bound argument
        String ems = "@org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity ";
        cases.add(new B("spelArg").auto("SpelArg")
                .src("probe/SpCfg.java", "package probe; " + CFG + ems + "public class SpCfg { }")
                .src("probe/SpCtl.java", "package probe; " + RC + "public class SpCtl { " + POST + "(\"/sp\") @org.springframework.security.access.prepost.PreAuthorize(\"#d.check()\") "
                        + "public int sp(" + BODY + "SpDto d) { return 1; } }")
                .src("probe/SpDto.java", "package probe; public class SpDto { public String v; public boolean check() { Mk.spelArg(); return true; } }")
                .web("POST /sp {\"v\":\"x\"}").build());

        // ---- Spring's conversion service / property editors on bound values
        cases.add(new B("paramConvert").auto("ParamOf", "ParamFrom", "ParamValueOf", "ParamFind", "ParamEditor")
                .src("probe/PcCtl.java", "package probe; " + RC + "public class PcCtl { "
                        + GET + "(\"/po\") public int po(@org.springframework.web.bind.annotation.RequestParam(\"v\") PoCode c) { return 1; } "
                        + GET + "(\"/pf\") public int pf(@org.springframework.web.bind.annotation.RequestParam(\"v\") PfCode c) { return 1; } "
                        + GET + "(\"/pv\") public int pv(@org.springframework.web.bind.annotation.RequestParam(\"v\") PvCode c) { return 1; } "
                        + GET + "(\"/pd\") public int pd(@org.springframework.web.bind.annotation.RequestParam(\"v\") PdEnt c) { return 1; } "
                        + GET + "(\"/pe\") public int pe(@org.springframework.web.bind.annotation.RequestParam(\"v\") PeCode c) { return 1; } }")
                .src("probe/PoCode.java", "package probe; public class PoCode { private PoCode() { } public static PoCode of(String s) { Mk.paramOf(); return new PoCode(); } }")
                .src("probe/PfCode.java", "package probe; public class PfCode { private PfCode() { } public static PfCode from(String s) { Mk.paramFrom(); return new PfCode(); } }")
                .src("probe/PvCode.java", "package probe; public class PvCode { private PvCode() { } public static PvCode valueOf(String s) { Mk.paramValueOf(); return new PvCode(); } }")
                .src("probe/PdEnt.java", "package probe; public class PdEnt { private PdEnt() { } public static PdEnt findPdEnt(String id) { Mk.paramFind(); return new PdEnt(); } }")
                .src("probe/PeCode.java", "package probe; public class PeCode { public PeCode() { } }")
                .src("probe/PeCodeEditor.java", "package probe; public class PeCodeEditor extends java.beans.PropertyEditorSupport { "
                        + "public void setAsText(String t) { Mk.paramEditor(); setValue(new PeCode()); } }")
                .web("GET /po?v=x", "GET /pf?v=x", "GET /pv?v=x", "GET /pd?v=x", "GET /pe?v=x").build());
        String[][] pk = {{"propsOf", "PropsOf", "public static %s of(String s) { Mk.propsOf(); return new %s(); }"},
                {"propsFrom", "PropsFrom", "public static %s from(String s) { Mk.propsFrom(); return new %s(); }"},
                {"propsValueOf", "PropsValueOf", "public static %s valueOf(String s) { Mk.propsValueOf(); return new %s(); }"}};
        for (String[] k : pk) {
            cases.add(new B(k[0]).auto(k[1])
                    .src("probe/QProps.java", "package probe; @org.springframework.boot.context.properties.ConfigurationProperties(\"qp\") public class QProps { "
                            + "private QCode code; public QCode getCode() { return code; } public void setCode(QCode c) { code = c; } }")
                    .src("probe/QCode.java", "package probe; public class QCode { private QCode() { } " + k[2].formatted("QCode", "QCode") + " }")
                    .src("probe/QCfg.java", "package probe; " + CFG + "@org.springframework.boot.context.properties.EnableConfigurationProperties(QProps.class) public class QCfg { }")
                    .res("application.properties", "qp.code=x\n").build());
        }
        cases.add(new B("propsEditor").auto("PropsEditor")
                .src("probe/QProps.java", "package probe; @org.springframework.boot.context.properties.ConfigurationProperties(\"qp\") public class QProps { "
                        + "private QCode code; public QCode getCode() { return code; } public void setCode(QCode c) { code = c; } }")
                .src("probe/QCode.java", "package probe; public class QCode { public QCode() { } }")
                .src("probe/QCodeEditor.java", "package probe; public class QCodeEditor extends java.beans.PropertyEditorSupport { "
                        + "public void setAsText(String t) { Mk.propsEditor(); setValue(new QCode()); } }")
                .src("probe/QCfg.java", "package probe; " + CFG + "@org.springframework.boot.context.properties.EnableConfigurationProperties(QProps.class) public class QCfg { }")
                .res("application.properties", "qp.code=x\n").build());
        cases.add(new B("valueAnnOf").auto("ValueAnnOf")
                .src("probe/VaBean.java", "package probe; " + C + "public class VaBean { public VaBean(@org.springframework.beans.factory.annotation.Value(\"${va:abc}\") VaCode c) { } }")
                .src("probe/VaCode.java", "package probe; public class VaCode { private VaCode() { } public static VaCode of(String s) { Mk.valueAnnOf(); return new VaCode(); } }").build());

        // ---- Spring's ParameterizedTypeReference, array class literals, intersection lambdas
        cases.add(new B("ptrRestTemplate").auto("Ptr")
                .src("probe/PtCtl.java", "package probe; " + RC + "public class PtCtl { private final org.springframework.core.env.Environment env; public PtCtl(org.springframework.core.env.Environment e) { env = e; } "
                        + "@org.springframework.web.bind.annotation.GetMapping(value = \"/src\", produces = \"application/json\") public String src() { return \"[{\\\"v\\\":\\\"a\\\"}]\"; } "
                        + GET + "(\"/ptr\") public int ptr() { java.util.List<PtDto> l = new org.springframework.web.client.RestTemplate().exchange(\"http://localhost:\" + env.getProperty(\"local.server.port\") + \"/src\", "
                        + "org.springframework.http.HttpMethod.GET, null, new org.springframework.core.ParameterizedTypeReference<java.util.List<PtDto>>() { }).getBody(); return l.size(); } }")
                .src("probe/PtDto.java", dto("PtDto", "ptr"))
                .web("GET /ptr").build());
        cases.add(new B("arrayLiteral").auto("ArrayLiteral")
                .src("probe/AlRun.java", "package probe; " + C + "public class AlRun " + CLR + " { public void run(String... a) throws Exception { "
                        + db + ".ObjectMapper m = new " + db + ".ObjectMapper(); AlDto[] r = m.readValue(\"[{\\\"v\\\":\\\"a\\\"}]\", AlDto[].class); } }")
                .src("probe/AlDto.java", dto("AlDto", "arrayLiteral")).build());
        cases.add(new B("lambdaMarker").auto("LambdaMarker")
                .src("probe/Hook2.java", "package probe; public interface Hook2 extends org.springframework.beans.factory.SmartInitializingSingleton { "
                        + "default void afterSingletonsInstantiated() { Mk.lambdaMarker(); } }")
                .src("probe/HmCfg.java", "package probe; " + CFG + "public class HmCfg { @org.springframework.context.annotation.Bean "
                        + "public Object hook2() { return (Runnable & Hook2) () -> { }; } }").build());
        return cases;
    }

    static Map<String, String> common(Case c) {
        Map<String, String> s = new TreeMap<>();
        s.put("probe/App.java", "package probe; @org.springframework.boot.autoconfigure.SpringBootApplication public class App { }");
        s.put("probe/Port.java", "package probe; public interface Port { void go(); }");
        s.put("probe/Ran.java", "package probe; public final class Ran { public static void ran(String n) { System.out.println(\"RAN \" + n); } }");
        s.put("probe/Target.java", "package probe; " + C + "public class Target { private final Port port; public Target(Port port) { this.port = port; } "
                + "@org.springframework.beans.factory.annotation.Autowired public Target() { this.port = null; } public void run() { if (port != null) port.go(); } }");
        s.put("probe/BeanUser.java", ib("probe", "BeanUser", C, "Mk.bean()"));
        List<String> ports = new ArrayList<>(COMMON_AUTO);
        ports.addAll(c.autoPorts());
        StringBuilder mk = new StringBuilder("package probe; public final class Mk {\n");
        for (String p : ports) {
            s.put("probe/P" + p + ".java", "package probe; public class P" + p + " implements Port { public void go() { Ran.ran(\"" + p + "\"); } }");
            if (p.equals("DeadChain") || p.equals("DeadMut")) {
                continue;
            }
            mk.append("  public static void ").append(Character.toLowerCase(p.charAt(0))).append(p.substring(1)).append("() { new Target(new P").append(p)
                    .append("()).run(); }\n");
        }
        mk.append("""
                  static void deadChainA() { new Target(new PDeadChain()).run(); }
                  static void deadChainB() { deadChainA(); }
                  static void deadMutA(int n) { if (n > 0) deadMutB(n - 1); else new Target(new PDeadMut()).run(); }
                  static void deadMutB(int n) { deadMutA(n); }
                }
                """);
        s.put("probe/Mk.java", mk.toString());
        if (c.web()) {
            s.put("probe/Sec.java", "package probe; " + CFG + "public class Sec { @org.springframework.context.annotation.Bean "
                    + "public org.springframework.security.web.SecurityFilterChain chain(org.springframework.security.config.annotation.web.builders.HttpSecurity http) throws Exception { "
                    + "return http.csrf(c -> c.disable()).authorizeHttpRequests(a -> a.anyRequest().permitAll()).build(); } }");
        }
        s.putAll(c.sources());
        return s;
    }

    /** The ports Spring doesn't run in a case (the probe's Spring runs): dead, and imprecise where the engine keeps them. */
    static Set<String> notRun(Fixture fixture, Case c) {
        Set<String> not = new TreeSet<>(List.of("Dead", "DeadChain", "DeadMut"));
        switch (c.name()) {
            case "deadClinit" -> not.addAll(List.of("DeadClinit", "DeadClinitHelper"));
            case "deadLiteral" -> not.add("DeadLit");
            case "liveLiteral" -> not.add("LiveLit");
            case "conditionsOff" -> not.addAll(List.of("ProfileOff", "CondOff"));
            case "sanityWeb" -> not.add("DtoHelper");
            case "autoConfig" -> {
                if (fixture.bootMajor() != 2) {
                    not.add("FactoriesAutoConfig");
                }
            }
            default -> {
            }
        }
        return not;
    }

    /** The cases whose code builds a class name: nothing is dead there. */
    static final Set<String> NOTHING_DEAD = Set.of("urlLoader", "classLoader", "forName3", "forNameProp", "beanDefReaderUtils");

    /**
     * Under {@code with domain spring, ignoreDeadCode}, every port Spring runs stays among {@code Target#run()}'s
     * {@code targets(c)}, complete, and the dead ones drop; the same through {@code m.callers}, and in the Java DSL. Off,
     * every port.
     */
    @ParameterizedTest
    @FixtureSource
    void everyPortSpringRunsStaysUnderIgnoreDeadCode(Fixture fixture, @TempDir Path dir) throws IOException {
        List<String> wrong = new ArrayList<>();
        String query = "from method m, m.calls c where m == probe.Target#run() select m, targets(c)";
        for (Case c : cases(fixture)) {
            if (c.aspectj()) {
                continue;
            }
            Path cd = dir.resolve(c.name());
            Path classes = compile(fixture, cd, common(c), c.resources(), false);
            try (FixtureScan scan = scan(fixture, cd, classes, false)) {
                String off = render(scan, "with domain spring { " + query + " }");
                String on = render(scan, "with domain spring, ignoreDeadCode { " + query + " }");
                List<String> all = new ArrayList<>(COMMON_AUTO);
                all.addAll(c.autoPorts());
                c.customPorts().forEach(port -> all.add(port.substring(1)));
                Set<String> not = notRun(fixture, c);
                boolean nothingDead = NOTHING_DEAD.contains(c.name());
                Set<String> offPorts = ports(off);
                Set<String> onPorts = ports(on);
                if (!offPorts.containsAll(all)) {
                    wrong.add(c.name() + ": off lacks " + all + " in " + offPorts);
                }
                if (!on.contains("ignoreDeadCode") || on.contains("partial")) {
                    wrong.add(c.name() + ": on's header " + on.lines().findFirst().orElse(""));
                }
                for (String port : all) {
                    boolean runs = !not.contains(port);
                    if (runs && !onPorts.contains(port)) {
                        wrong.add(c.name() + ": P" + port + " runs in Spring, dropped under ignoreDeadCode");
                    }
                    if (!nothingDead && List.of("Dead", "DeadChain", "DeadMut", "DeadLit").contains(port) && onPorts.contains(port)) {
                        wrong.add(c.name() + ": P" + port + " is dead, kept under ignoreDeadCode");
                    }
                    if (runs) {
                        String callers = render(scan, "with domain spring, ignoreDeadCode { from method m, m.callers c where m == probe.P" + port
                                + "#go() select c.method }");
                        if (!callers.contains("\nprobe.Target#run()")) {
                            wrong.add(c.name() + ": P" + port + "'s callers under ignoreDeadCode lack Target#run()");
                        }
                    }
                }
                LiveCode live = LiveCode.of(scan.scan(), LiveCode.active(LiveCode.installed(), Domains.of("spring")));
                if (live.all() != nothingDead) {
                    wrong.add(c.name() + ": LiveCode.all() " + live.all());
                }
                // Java: the same ports, and its text renders the same.
                Var<MethodRef> m = CodeFacts.METHOD.as("m");
                Var<CallSite> site = m.get(CodeTypes.CALLS).as("c");
                Supplier<Query<Row1<List<MethodRef>>>> java = () -> from(m, site).where(m.subtypeOf(TypeRef.named("probe.Target").method("run")))
                        .select(Proxies.TARGETS.call(site));
                Query<Row1<List<MethodRef>>> javaOn = Settings.inheritAndOverride().ignoreDeadCode(true).call(java::get);
                Set<String> javaPorts = ports(javaOn.rows(scan.scan()).getFirst().value().first().stream().map(CodeTypes::render).toList().toString());
                if (!javaPorts.equals(onPorts)) {
                    wrong.add(c.name() + ": Java " + javaPorts + ", text " + onPorts);
                }
                if (!javaOn.evaluate(scan.scan()).render().equals(render(scan, javaOn.toText()))) {
                    wrong.add(c.name() + ": Java's render differs from its text's");
                }
                if (!render(scan, "with domain spring { " + query + " }").equals(off)) {
                    wrong.add(c.name() + ": off moved after an on query");
                }
            }
        }
        assertThat(wrong).isEmpty();
    }

    /**
     * A customizer registered through {@code BeanDefinitionReaderUtils} with a built name, and a {@code @Bean} lambda in
     * an imported configuration's member class, both run in Spring ({@code GET /bdr/x} and {@code GET /nest/x} answer
     * 200, ignored; {@code GET /dead/x} 401). Under the setting both read {@code UNKNOWN ×4}, as off, not
     * {@code FALSE ×4}. The member class alone ({@code #nest()}, without the registrar's built name, which makes nothing
     * dead) is checked too.
     */
    @ParameterizedTest
    @FixtureSource
    void aCustomizerSpringRunsStillIgnoresUnderIgnoreDeadCode(Fixture fixture, @TempDir Path dir) throws IOException {
        String ign = fixture.bootMajor() == 2 ? "antMatchers" : "requestMatchers";
        String imports = "package probe; import org.springframework.security.config.annotation.web.builders.WebSecurity; "
                + "import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer; ";
        Map<String, String> s = new TreeMap<>();
        s.put("probe/App.java", "package probe; @org.springframework.boot.autoconfigure.SpringBootApplication public class App { }");
        s.put("probe/BdrCust.java", imports + "public class BdrCust implements WebSecurityCustomizer { public void customize(WebSecurity w) { "
                + "System.out.println(\"RAN BdrCust\"); w.ignoring()." + ign + "(\"/bdr/**\"); } }");
        s.put("probe/NestCfg.java", "package other; " + CFG + "public class NestCfg { " + CFG + "public static class Inner { "
                + "@org.springframework.context.annotation.Bean public org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer nest() { "
                + "return w -> { System.out.println(\"RAN Nest\"); w.ignoring()." + ign + "(\"/nest/**\"); }; } } }");
        s.put("probe/BdrReg.java", "package probe; public class BdrReg implements org.springframework.context.annotation.ImportBeanDefinitionRegistrar { "
                + "public void registerBeanDefinitions(org.springframework.core.type.AnnotationMetadata m, org.springframework.beans.factory.support.BeanDefinitionRegistry r) { "
                + "try { r.registerBeanDefinition(\"bdrCust\", org.springframework.beans.factory.support.BeanDefinitionReaderUtils.createBeanDefinition(null, "
                + "BdrReg.class.getPackageName() + \".BdrCust\", null)); } catch (ClassNotFoundException e) { throw new IllegalStateException(e); } } }");
        s.put("probe/BdrCfg.java", "package probe; " + CFG + "@org.springframework.context.annotation.Import({BdrReg.class, other.NestCfg.class}) public class BdrCfg { }");
        s.put("probe/Dead.java", imports + "public class Dead { static void dead(WebSecurity w) { w.ignoring()." + ign + "(\"/dead/**\"); } }");
        s.put("probe/Endpoints.java", "package probe; " + RC + "public class Endpoints { "
                + GET + "(\"/bdr/x\") public String bdr() { return \"\"; } " + GET + "(\"/nest/x\") public String nest() { return \"\"; } "
                + GET + "(\"/dead/x\") public String dead() { return \"\"; } }");
        // NestCfg lives in package other; javac takes the path as given.
        Map<String, String> sources = new TreeMap<>();
        s.forEach((k, v) -> sources.put(k.equals("probe/NestCfg.java") ? "other/NestCfg.java" : k, v));
        Path cd = dir.resolve("g3");
        Path classes = compile(fixture, cd, sources, Map.of(), false);
        String text = """
                import def webRoots, ignoredAll, ignoredSome from "security-endpoints.query"
                with domain spring%s {
                def rawAll(r: RequestPattern) = exists webRoots() w, trace i
                    where i.root == w.root and i.grammar == "httpSecurity" and i.kind == "Ignore" and covers(i.request, r)
                def rawSome(r: RequestPattern) = exists webRoots() w, trace i
                    where i.root == w.root and i.grammar == "httpSecurity" and i.kind == "Ignore" and overlaps(i.request, r)
                from handler h select h.method, rawAll(h.request), rawSome(h.request), ignoredAll(h.request), ignoredSome(h.request)
                    orderedBy h.method
                }
                """;
        try (FixtureScan scan = scan(fixture, cd, classes, false)) {
            List<String> off = rows(scan, text.formatted(""));
            List<String> on = rows(scan, text.formatted(", ignoreDeadCode"));
            for (String endpoint : List.of("bdr", "nest", "dead")) {
                String method = "probe.Endpoints#" + endpoint + "()";
                assertThat(line(off, method)).isEqualTo(method + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
                // The registrar's built name makes nothing dead, so #dead() is UNKNOWN too (sound; Spring answers 401).
                assertThat(line(on, method)).as(endpoint).isEqualTo(method + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            }
        }
        // Without the registrar: the member class's lambda still runs; #dead() alone is dead.
        Map<String, String> nest = new TreeMap<>(sources);
        nest.remove("probe/BdrReg.java");
        nest.remove("probe/BdrCust.java");
        nest.put("probe/BdrCfg.java", "package probe; " + CFG + "@org.springframework.context.annotation.Import(other.NestCfg.class) public class BdrCfg { }");
        Path nestDir = dir.resolve("nest");
        Path nestClasses = compile(fixture, nestDir, nest, Map.of(), false);
        try (FixtureScan scan = scan(fixture, nestDir, nestClasses, false)) {
            List<String> on = rows(scan, text.formatted(", ignoreDeadCode"));
            assertThat(line(on, "probe.Endpoints#nest()")).isEqualTo("probe.Endpoints#nest() | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            assertThat(line(on, "probe.Endpoints#dead()")).isEqualTo("probe.Endpoints#dead() | FALSE | FALSE | FALSE | FALSE");
        }
    }

    /**
     * Each library domain's rule runs where that domain is in scope, or one that includes it ({@code spring}), and not
     * elsewhere: JPA's entity callbacks and listeners ({@code jpa}), a Spring Data fragment found by its {@code Impl}
     * name and a repository's default method ({@code springData}), a class a Jackson mapper reads ({@code jackson}). The
     * persistence and Spring Data types are stubs compiled with the case (no generation's main classpath has them); the
     * domains read them by name, as on a real classpath. And the core's own rule, with no domain: a lambda of an
     * application interface reaches its default methods.
     */
    @ParameterizedTest
    @FixtureSource
    void eachLibraryDomainsRulesRunWhereItIsInScope(Fixture fixture, @TempDir Path dir) throws IOException {
        String mapper = fixture.bootMajor() == 4 ? "tools.jackson.databind.ObjectMapper" : "com.fasterxml.jackson.databind.ObjectMapper";
        Case c = new B("domains").auto("JpaCallback", "JpaListener", "DataFragment", "DataDefault", "JacksonOnly", "CoreDefault")
                .src("jakarta/persistence/Entity.java", "package jakarta.persistence; @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) "
                        + "public @interface Entity { }")
                .src("jakarta/persistence/PrePersist.java", "package jakarta.persistence; @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) "
                        + "public @interface PrePersist { }")
                .src("jakarta/persistence/PostLoad.java", "package jakarta.persistence; @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) "
                        + "public @interface PostLoad { }")
                .src("jakarta/persistence/EntityListeners.java", "package jakarta.persistence; @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) "
                        + "public @interface EntityListeners { Class<?>[] value(); }")
                .src("org/springframework/data/repository/Repository.java", "package org.springframework.data.repository; public interface Repository<T, ID> { }")
                .src("probe/Order.java", "package probe; @jakarta.persistence.Entity @jakarta.persistence.EntityListeners(OrderListener.class) public class Order { "
                        + "@jakarta.persistence.PrePersist void before() { Mk.jpaCallback(); } }")
                .src("probe/OrderListener.java", "package probe; public class OrderListener { @jakarta.persistence.PostLoad void loaded(Object o) { Mk.jpaListener(); } }")
                .src("probe/OrderRepoCustom.java", "package probe; public interface OrderRepoCustom { void custom(); }")
                .src("probe/OrderRepoCustomImpl.java", "package probe; public class OrderRepoCustomImpl implements OrderRepoCustom { public void custom() { Mk.dataFragment(); } }")
                .src("probe/OrderRepo.java", "package probe; public interface OrderRepo extends org.springframework.data.repository.Repository<Order, Long>, OrderRepoCustom { "
                        + "default void touch() { Mk.dataDefault(); } }")
                .src("probe/JoDto.java", "package probe; public class JoDto { public void setName(String n) { Mk.jacksonOnly(); } }")
                .src("probe/JoMain.java", "package probe; public class JoMain { public static void main(String[] a) throws Exception { new " + mapper
                        + "().readValue(\"{}\", JoDto.class); CoreHook h = () -> { }; h.fire(); } }")
                .src("probe/CoreHook.java", "package probe; public interface CoreHook { void fire(); default void dflt() { Mk.coreDefault(); } }").build();
        Path classes = compile(fixture, dir, common(c), Map.of(), false);
        String query = "from method m, m.calls c where m == probe.Target#run() select m, targets(c)";
        try (FixtureScan scan = scan(fixture, dir, classes, false)) {
            Set<String> off = ports(render(scan, "with domain spring { " + query + " }"));
            assertThat(off).containsAll(c.autoPorts());
            Map<String, Set<String>> on = new TreeMap<>();
            on.put("spring", ports(render(scan, "with domain spring, ignoreDeadCode { " + query + " }")));
            // targets(c) is spring's; under another domain alone, read what the walk reaches (Java derives the same set).
            for (String domain : List.of("jpa", "springData", "jackson", "servlet", "validation")) {
                LiveCode live = LiveCode.of(scan.scan(), LiveCode.active(LiveCode.installed(), Domains.of(domain)));
                Set<String> reached = new TreeSet<>();
                for (String port : List.of("Bean", "Dead", "DeadChain", "DeadMut", "JpaCallback", "JpaListener", "DataFragment", "DataDefault", "JacksonOnly", "CoreDefault")) {
                    if (live.reaches(MethodRef.of(TypeName.of("probe.P" + port), "<init>", "()V"))) {
                        reached.add(port);
                    }
                }
                on.put(domain, reached);
            }
            LiveCode core = LiveCode.of(scan.scan(), List.of());
            assertThat(core.reaches(MethodRef.of(TypeName.of("probe.CoreHook"), "dflt", "()V"))).isTrue();
            assertThat(core.reaches(MethodRef.of(TypeName.of("probe.JoDto"), "setName", "(Ljava/lang/String;)V"))).isFalse();
        }
    }

    private static List<String> rows(FixtureScan scan, String text) {
        return Queries.run("ignores", text, scan.scan(), QueryFile.LIBRARY).results().getLast().render().lines().map(String::strip).toList();
    }

    private static String line(List<String> rows, String method) {
        List<String> matching = rows.stream().filter(row -> row.startsWith(method + " |")).toList();
        assertThat(matching).as("rows for %s in %s", method, rows).hasSize(1);
        return matching.getFirst();
    }

    static final Pattern PORT = Pattern.compile("probe\\.P(\\w+)#go\\(");

    static Set<String> ports(String render) {
        Set<String> s = new TreeSet<>();
        Matcher m = PORT.matcher(render);
        while (m.find()) {
            s.add(m.group(1));
        }
        return s;
    }

    static String render(FixtureScan scan, String text) {
        return Queries.run("t", text, scan.scan()).results().getLast().render();
    }

    static Path compile(Fixture fixture, Path dir, Map<String, String> sources, Map<String, String> resources, boolean aspectj) throws IOException {
        Fixture.SourceSet main = fixture.main();
        Path classes = Files.createDirectories(dir.resolve("classes"));
        List<String> libs = new ArrayList<>(main.libraries().stream().map(library -> library.path().toString()).toList());
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-g", "-parameters", "-proc:none", "-nowarn", "--release",
                Integer.toString(Math.max(main.release(), 17)), "-classpath", String.join(File.pathSeparator, libs)));
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = dir.resolve("src").resolve(source.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue());
            args.add(file.toString());
        }
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
        assertThat(status).as(dir + ": " + errors.toString(StandardCharsets.UTF_8)).isZero();
        for (Map.Entry<String, String> resource : resources.entrySet()) {
            Path file = classes.resolve(resource.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, resource.getValue());
        }
        return classes;
    }

    static FixtureScan scan(Fixture fixture, Path dir, Path classes, boolean aspectj) {
        Inputs.Builder input = Inputs.builder().application(classes);
        fixture.main().libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of("live-domains-" + fixture.name() + "-" + dir.getFileName(), input.librariesComplete(true).build());
    }
}
