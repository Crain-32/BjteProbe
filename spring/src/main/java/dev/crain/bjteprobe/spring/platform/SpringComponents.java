package dev.crain.bjteprobe.spring.platform;

import dev.crain.bjteprobe.core.Component;

/** The components whose versions decide how Spring code is read. */
public final class SpringComponents {
    /** Versioned as spring-core. */
    public static final Component SPRING_FRAMEWORK = new Component("spring-framework");
    /** Versioned as spring-boot, or the archive's Spring-Boot-Version. */
    public static final Component SPRING_BOOT = new Component("spring-boot");
    /** Versioned as spring-security-core. */
    public static final Component SPRING_SECURITY = new Component("spring-security");
    /** com.fasterxml.jackson.core:jackson-databind. */
    public static final Component JACKSON2 = new Component("jackson2");
    /** tools.jackson.core:jackson-databind. */
    public static final Component JACKSON3 = new Component("jackson3");
    /** The Servlet specification version: below 5.0 is javax.servlet, 5.0 and later is jakarta.servlet. */
    public static final Component SERVLET_API = new Component("servlet-api");
    /** Versioned as reactor-core. */
    public static final Component REACTOR = new Component("reactor-core");

    private SpringComponents() {
    }
}
