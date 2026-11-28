package dev.crain.bjteprobe.spring.platform;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.platform.WebApplication.WebApplicationType;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Spring Boot's web application type as a version fact, the {@code webApplicationType} relation of the
 * {@code spring.platform} domain: what {@code SpringApplication} deduces from the classpath, which decides the
 * application context Boot creates, and so {@code @ConditionalOnWebApplication}. {@code spring.main.web-application-type}
 * overrides it; the row names that key, and {@code Enabled} reads it under the statement's assumptions.
 *
 * <p>Checked with javap in spring-boot 2.7.18, every 3.x minor's .0 and latest patch (3.0.0 to 3.5.16), 4.0.0 to
 * 4.0.10, 4.1.0 and 4.2.0, and in spring-boot-webmvc and spring-boot-webflux 4.0.1, 4.0.10, 4.1.0 and 4.2.0. Each
 * strategy is the relation's body for its Boot range ({@link FactStrategy#body}); below 2.7 there is none, so no rows,
 * incomplete, with {@code NO_BODY}.
 *
 * <p>Not modelled (each would decide another type at runtime): {@code SpringApplication.setWebApplicationType(..)} or
 * {@code SpringApplicationBuilder.web(..)} in the application's code; a {@code WebApplicationType$Deducer} the
 * application registers itself (4.0.1 on); and, in Boot 4, a context type no {@code ApplicationContextFactory} on the
 * classpath creates.
 */
public final class WebApplicationTypes {
    public static final RelationDef<WebApplication> WEB_APPLICATION_TYPE = RelationDef.of("webApplicationType", WebApplication.TYPE);

    /**
     * Boot 2.7 (2.7.18) and 3.0 to 4.0.0 (3.0.0 to 3.5.16, 4.0.0): {@code WebApplicationType.deduceFromClasspath()}.
     * REACTIVE when DispatcherHandler is there and neither DispatcherServlet nor Jersey's ServletContainer is; otherwise
     * SERVLET when the Servlet API ({@code javax.servlet.Servlet} in 2.7, {@code jakarta.servlet.Servlet} from 3.0) and
     * ConfigurableWebApplicationContext are both there; otherwise NONE. So both stacks together are SERVLET.
     */
    static final FactStrategy FROM_CLASSPATH_TWO = FactStrategy.body("platform.web-application-type.2.7",
            new Applicability.InRange(SpringComponents.SPRING_BOOT, VersionRange.between("2.7", "3.0")), List.of(WEB_APPLICATION_TYPE),
            WebApplicationTypes::fromClasspath);
    static final FactStrategy FROM_CLASSPATH_THREE = FactStrategy.body("platform.web-application-type.3.0",
            new Applicability.InRange(SpringComponents.SPRING_BOOT, VersionRange.between("3.0", "4.0.1")), List.of(WEB_APPLICATION_TYPE),
            WebApplicationTypes::fromClasspath);
    /**
     * Boot 4.0.1 on (4.0.1 to 4.0.10, 4.1.0, 4.2.0): {@code WebApplicationType.deduce()} asks the
     * {@code WebApplicationType$Deducer}s spring.factories lists, in {@code @Order}, and the first answer wins:
     * spring-boot-webmvc's ({@code @Order(10)}) is SERVLET when the Servlet API, DispatcherServlet and
     * ConfigurableWebApplicationContext are there; spring-boot-webflux's ({@code @Order(20)}) is REACTIVE when Reactor's
     * Mono and DispatcherHandler are. Without an answer, SERVLET when the Servlet API and ConfigurableWebApplicationContext
     * are there, otherwise NONE. So both stacks together are SERVLET, and spring-webflux without Boot's webflux module
     * (a WebClient-only application) makes nothing REACTIVE. Unlike {@code deduceFromClasspath}, the deducers don't check
     * Jersey's ServletContainer.
     */
    static final FactStrategy FROM_DEDUCERS = FactStrategy.body("platform.web-application-type.4.0.1",
            new Applicability.InRange(SpringComponents.SPRING_BOOT, VersionRange.atLeast("4.0.1")), List.of(WEB_APPLICATION_TYPE),
            WebApplicationTypes::fromDeducers);

    private WebApplicationTypes() {
    }

    public static List<FactStrategy> strategies() {
        return List.of(FROM_CLASSPATH_TWO, FROM_CLASSPATH_THREE, FROM_DEDUCERS);
    }

    private static void fromClasspath(Extraction extraction) {
        Indicators on = new Indicators(extraction);
        Tri webflux = on.present(SpringFramework.DISPATCHER_HANDLER);
        Tri webmvc = on.present(SpringFramework.DISPATCHER_SERVLET);
        Tri jersey = on.present(SpringBoot.JERSEY_INDICATOR);
        Tri servlet = on.present(SpringBoot.SERVLET_INDICATOR).and(on.present(SpringFramework.CONFIGURABLE_WEB_APPLICATION_CONTEXT));
        Set<WebApplicationType> types = first(webflux.and(webmvc.not()).and(jersey.not()), WebApplicationType.REACTIVE,
                () -> first(servlet, WebApplicationType.SERVLET, () -> EnumSet.of(WebApplicationType.NONE)));
        add(extraction, types, on.render(), "deduceFromClasspath()");
    }

    private static void fromDeducers(Extraction extraction) {
        Indicators on = new Indicators(extraction);
        Tri servletApi = on.present(SpringBoot.SERVLET_INDICATOR).and(on.present(SpringFramework.CONFIGURABLE_WEB_APPLICATION_CONTEXT));
        Tri webmvc = on.present(SpringBoot.WEB_MVC_TYPE_DEDUCER).and(servletApi).and(on.present(SpringFramework.DISPATCHER_SERVLET));
        Tri webflux = on.present(SpringBoot.WEB_FLUX_TYPE_DEDUCER).and(on.present(SpringBoot.REACTOR_INDICATOR))
                .and(on.present(SpringFramework.DISPATCHER_HANDLER));
        Set<WebApplicationType> types = first(webmvc, WebApplicationType.SERVLET, () -> first(webflux, WebApplicationType.REACTIVE,
                () -> first(servletApi, WebApplicationType.SERVLET, () -> EnumSet.of(WebApplicationType.NONE))));
        add(extraction, types, on.render(), "deduce()");
    }

    /** {@code type} when {@code holds}, else what {@code otherwise} gives; both when it may hold. */
    private static Set<WebApplicationType> first(Tri holds, WebApplicationType type, Supplier<Set<WebApplicationType>> otherwise) {
        return switch (holds) {
            case TRUE -> EnumSet.of(type);
            case FALSE -> otherwise.get();
            case UNKNOWN -> {
                Set<WebApplicationType> types = EnumSet.of(type);
                types.addAll(otherwise.get());
                yield types;
            }
        };
    }

    private static void add(Extraction extraction, Set<WebApplicationType> types, String indicators, String method) {
        String key = String.join(", ", extraction.scan().vocabulary().resolve(SpringBoot.WEB_APPLICATION_TYPE_PROPERTY).names());
        String owner = extraction.scan().vocabulary().resolve(SpringBoot.WEB_APPLICATION_TYPE).names().stream().findFirst()
                .orElse(SpringBoot.WEB_APPLICATION_TYPE.candidates().getFirst().name());
        Location source = Location.member(owner, method);
        for (WebApplicationType type : types) {
            String reason = "Boot deduces " + type + " from the classpath (" + indicators + ")" + (types.size() > 1 ? ", if what isn't known allows" : "");
            Fact<WebApplication> row = Fact.of(new WebApplication(type, reason, key, source), new Evidence(reason, source));
            extraction.add(WEB_APPLICATION_TYPE, types.size() > 1 ? row.withTruth(Tri.UNKNOWN) : row);
        }
    }

    /** Which indicator classes the classpath has, by the spellings this Boot version reads, with a note of each. */
    private static final class Indicators {
        private final Extraction extraction;
        private final List<String> notes = new ArrayList<>();

        Indicators(Extraction extraction) {
            this.extraction = extraction;
        }

        /** Whether a spelling of {@code symbol} this scan's versions expect is on the classpath. */
        Tri present(TypeSym symbol) {
            Tri present = Tri.FALSE;
            String shown = null;
            for (Candidate candidate : symbol.candidates()) {
                if (extraction.platform().in(candidate.component(), candidate.expected()) == Tri.FALSE) {
                    continue;
                }
                present = present.or(classPresent(candidate.name()));
                shown = shown == null ? simpleName(candidate.name()) : shown;
            }
            if (shown != null) {
                notes.add(shown + (present == Tri.TRUE ? " present" : present == Tri.FALSE ? " absent" : " maybe present"));
            }
            return present;
        }

        String render() {
            return String.join(", ", notes.stream().distinct().toList());
        }

        private Tri classPresent(String name) {
            Optional<CodeIndex> index = extraction.scan().facet(CodeIndex.class);
            if (index.isPresent() && index.get().type(TypeName.of(name)).isPresent()) {
                return Tri.TRUE;
            }
            return extraction.platform().classPresent(name);
        }

        private static String simpleName(String binaryName) {
            return binaryName.substring(binaryName.lastIndexOf('.') + 1);
        }
    }
}
