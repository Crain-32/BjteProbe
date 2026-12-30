// Spring Boot 2.7: Framework 5.3, Security 5.7, Jackson 2, javax.*
plugins {
    id("bjteprobe.fixture")
}

fixture {
    boot(libs.versions.boot27.get())
    sourceSet("main", release = 11)
    // Java 8 class files: StringBuilder concatenation and access$NNN accessors instead of nestmates.
    sourceSet("old", release = 8)
    // Without -parameters: Framework 5.3 still names parameters from the local variable table (gone from 6.1).
    sourceSet("noparams", release = 11, parameters = false)
    // A WebFlux-only application of its own: Boot deduces REACTIVE from its classpath. Its own scan and goldens.
    sourceSet("reactive", release = 11, standalone = true)
    // A servlet application of its own holding the chain configurations Security refuses or that leave chains dead
    // (fixture.findings), so the main application is one Spring starts. Its own scan and goldens.
    sourceSet("findings", release = 11, standalone = true)
    // An application Spring refuses to start, one shape per class (fixture.startup): its own scan, read by
    // StartupRefusedTest, so the other applications stay ones Spring starts.
    sourceSet("startup", release = 11, standalone = true)
    // Chains handed to code the tracer doesn't follow, and kept lambdas (fixture.handoff). Its own scan, read by
    // HandoffTest only, so the authorization server it uses stays off the main application's classpath.
    sourceSet("handoff", release = 11, standalone = true)
    // WebSecurity customizers whose code no bean, or an unread bean, may run (fixture.ignores). Its own scan, read by
    // IgnoresDeadCodeTest only: an unread customizer bean would change the findings application's answers.
    sourceSet("ignores", release = 11, standalone = true)
    // A role hierarchy and a router whose chains are handed on (fixture.grammarreads). Its own scan, read by
    // GrammarReadsTest only, so the main application's answers don't move.
    sourceSet("grammarreads", release = 11, standalone = true)
    // Spring's choice of injected bean (fixture.beanparity): its own scan, read by BeanParityTest.
    sourceSet("beanparity", release = 11, standalone = true)
    // Call paths for the code built-in's reaches(a, b) (fixture.reach): its own scan, read by ReachesTest only, so the
    // main application's answers don't move.
    sourceSet("reach", release = 11, standalone = true)
    // Flow paths from endpoints to a repository through a cache (fixture.route): its own scan, so the main
    // application's answers don't move.
    sourceSet("route", release = 11, standalone = true)
    // The profiles the config files activate, as Boot binds them (fixture.profiles): its own scan, read by
    // EnvironmentTest only, so the main application's profiles don't move.
    sourceSet("profiles", release = 11, standalone = true)
    // An application whose config files activate no profile (fixture.profiles.fallback), so the fallback applies.
    sourceSet("fallbackprofiles", release = 11, standalone = true)
    // Config files read as Boot reads them (fixture.configfiles): encodings, file types and orders, YAML scalars.
    sourceSet("configfiles", release = 11, standalone = true)
    // A call chain of 1000 methods, longer than summaries nest on one Java stack, beside one of 3 (fixture.deep): its own
    // scan, read by DeepChainFlowTest and the executable's test only. Chain.java is generated (ChainSourcesTask).
    sourceSet("deep", release = 11, standalone = true)
    // Method security under @EnableGlobalMethodSecurity's three sources (fixture.globalsecurity): its own scan, read by
    // ProxiesTest only, so the main application's interceptors don't change.
    sourceSet("globalsecurity", release = 11, standalone = true)
    // Method security under @EnableMethodSecurity (fixture.methodadvice): its own scan, read by ProxiesTest only, so the
    // main application's answers don't move.
    sourceSet("methodadvice", release = 11, standalone = true)
    // Security 5 adapters, one inheriting the adapter's own configure(HttpSecurity) (fixture.adapters): its own scan, read by
    // EndpointQueriesTest, since adapters can't stand beside the main application's chain beans.
    sourceSet("adapters", release = 11, standalone = true)
    // Security chains built without HttpSecurity, and what chains do with requests no rule matches (fixture.chains): its own
    // scan, read by EndpointQueriesTest, so the main application's answers don't move.
    sourceSet("chains", release = 11, standalone = true)
    // Security beans whose conditions are off (fixture.conditionaldefaults): its own scan, read by SecurityDefaultsTest.
    sourceSet("conditionaldefaults", release = 11, standalone = true)
    // @Bean methods a configuration overrides without @Bean (fixture.overrides): its own scan, read by SecurityDefaultsTest
    // and EndpointQueriesTest, so the main application's answers don't move.
    sourceSet("overrides", release = 11, standalone = true)
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-webflux")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    // JdbcTemplate (a flow sink) and spring-tx (@Transactional), for fixture.proxies.
    implementation("org.springframework:spring-jdbc")

    "reactiveImplementation"("org.springframework.boot:spring-boot-starter-webflux")
    // WebFlux security for the reactive application's endpoints (fixture.webflux.security).
    "reactiveImplementation"("org.springframework.boot:spring-boot-starter-security")

    // The findings application (fixture.findings): MVC and Security only.
    "findingsImplementation"("org.springframework.boot:spring-boot-starter-web")
    "findingsImplementation"("org.springframework.boot:spring-boot-starter-security")

    // The startup application (fixture.startup): MVC and Security only.
    "startupImplementation"("org.springframework.boot:spring-boot-starter-web")
    "startupImplementation"("org.springframework.boot:spring-boot-starter-security")

    // The handoff application (fixture.handoff), with the authorization server whose defaults set a chain's matcher.
    "handoffImplementation"("org.springframework.boot:spring-boot-starter-web")
    "handoffImplementation"("org.springframework.boot:spring-boot-starter-security")
    "handoffImplementation"("org.springframework.security:spring-security-oauth2-authorization-server:0.4.5") {
        // 0.4.5 is built on Security 5.8; its own dependencies would move this application off 5.7.
        isTransitive = false
    }

    // The ignores application (fixture.ignores), MVC and Security only.
    "ignoresImplementation"("org.springframework.boot:spring-boot-starter-web")
    "ignoresImplementation"("org.springframework.boot:spring-boot-starter-security")

    // The grammar reads application (fixture.grammarreads), MVC and Security only.
    "grammarreadsImplementation"("org.springframework.boot:spring-boot-starter-web")
    "grammarreadsImplementation"("org.springframework.boot:spring-boot-starter-security")
    // The bean parity application (fixture.beanparity): Spring's choice of injected bean in shapes easy to get wrong.
    // Its own scan, read by BeanParityTest only: several shapes make Spring fail to start. The other @Resource and @Inject
    // family (jakarta, which Framework 5.3 doesn't process) beside javax (jakarta.annotation-api 2.1.1 replaces Boot's
    // 1.3.5, which holds the javax package, so javax.annotation-api 1.3.2 keeps it).
    "beanparityImplementation"("org.springframework.boot:spring-boot-starter")
    "beanparityImplementation"("javax.annotation:javax.annotation-api:1.3.2")
    "beanparityImplementation"("jakarta.annotation:jakarta.annotation-api:2.1.1")
    "beanparityImplementation"("jakarta.inject:jakarta.inject-api:2.0.1")
    // The reach application (fixture.reach): MVC, and a RestTemplate for its outbound call.
    "reachImplementation"("org.springframework.boot:spring-boot-starter-web")
    // The route application (fixture.route): MVC, Spring Data Commons for Repository; caching is in spring-context.
    "routeImplementation"("org.springframework.boot:spring-boot-starter-web")
    "routeImplementation"("org.springframework.data:spring-data-commons")
    // The profiles application (fixture.profiles): Boot's config data and nothing else.
    "profilesImplementation"("org.springframework.boot:spring-boot-starter")
    "fallbackprofilesImplementation"("org.springframework.boot:spring-boot-starter")
    "configfilesImplementation"("org.springframework.boot:spring-boot-starter")
    // The deep application (fixture.deep): MVC, Spring Data Commons for Repository.
    "deepImplementation"("org.springframework.boot:spring-boot-starter-web")
    "deepImplementation"("org.springframework.data:spring-data-commons")
    // The global method security application (fixture.globalsecurity): Security only.
    "globalsecurityImplementation"("org.springframework.boot:spring-boot-starter-security")
    // The method security application (fixture.methodadvice): Security only.
    "methodadviceImplementation"("org.springframework.boot:spring-boot-starter-security")
    // The adapters application (fixture.adapters): MVC and Security only.
    "adaptersImplementation"("org.springframework.boot:spring-boot-starter-web")
    "adaptersImplementation"("org.springframework.boot:spring-boot-starter-security")
    // The chains application (fixture.chains): MVC and Security only.
    "chainsImplementation"("org.springframework.boot:spring-boot-starter-web")
    "chainsImplementation"("org.springframework.boot:spring-boot-starter-security")
    // The conditional defaults application (fixture.conditionaldefaults): MVC and Security only.
    "conditionaldefaultsImplementation"("org.springframework.boot:spring-boot-starter-web")
    "conditionaldefaultsImplementation"("org.springframework.boot:spring-boot-starter-security")
    // The overrides application (fixture.overrides): MVC and Security only.
    "overridesImplementation"("org.springframework.boot:spring-boot-starter-web")
    "overridesImplementation"("org.springframework.boot:spring-boot-starter-security")
}

// fixture.deep's Chain: 1000 calls one inside another, generated rather than written out.
val deepChain = tasks.register<bjteprobe.ChainSourcesTask>("deepChainSources") {
    packageName.set("fixture.deep")
    length.set(1000)
    output.set(layout.buildDirectory.dir("generated/sources/deepChain"))
}
sourceSets.named("deep") { java.srcDir(deepChain) }
