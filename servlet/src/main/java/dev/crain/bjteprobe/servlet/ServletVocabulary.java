package dev.crain.bjteprobe.servlet;

import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.VersionRange;
import java.util.List;

/**
 * What the {@code servlet} domain reads, by vocabulary symbol: the Servlet API's component annotations, javax before
 * Servlet 5.0 and jakarta from it (every spelling a candidate: the classpath decides), and Boot's
 * {@code @ServletComponentScan}, in {@code web.servlet} before Boot 4.0 and in {@code web.server.servlet.context} from
 * it (both spellings candidates too).
 */
public final class ServletVocabulary {
    static final Component SERVLET_API = new Component("servlet-api");
    static final Component SPRING_BOOT = new Component("spring-boot");

    /** {@code @WebServlet}: a servlet the container registers. */
    public static final TypeSym WEB_SERVLET = servlet("WebServlet");
    /** {@code @WebFilter}: a filter the container registers. */
    public static final TypeSym WEB_FILTER = servlet("WebFilter");
    /** {@code @WebListener}: a listener the container registers. */
    public static final TypeSym WEB_LISTENER = servlet("WebListener");
    /** Boot's {@code @ServletComponentScan}: Boot registers the classes the three annotations above mark. */
    public static final TypeSym SERVLET_COMPONENT_SCAN = new TypeSym("servlet.ServletComponentScan", List.of(
            new Candidate("org.springframework.boot.web.servlet.ServletComponentScan", SPRING_BOOT, VersionRange.ALL),
            new Candidate("org.springframework.boot.web.server.servlet.context.ServletComponentScan", SPRING_BOOT, VersionRange.ALL)));

    private ServletVocabulary() {
    }

    /** Every symbol this class declares. */
    public static List<Symbol> symbols() {
        return List.of(WEB_SERVLET, WEB_FILTER, WEB_LISTENER, SERVLET_COMPONENT_SCAN);
    }

    private static TypeSym servlet(String name) {
        return new TypeSym("servlet." + name, List.of(new Candidate("javax.servlet.annotation." + name, SERVLET_API, VersionRange.ALL),
                new Candidate("jakarta.servlet.annotation." + name, SERVLET_API, VersionRange.ALL)));
    }
}
