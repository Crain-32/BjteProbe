// Spring Boot 4.2: Framework 7.1, Security 7.2, Jackson 3 (tools.jackson), jakarta.*, Boot's module split
plugins {
    id("bjteprobe.fixture")
}

fixture {
    boot(libs.versions.boot42.get())
    sourceSet("main", release = 21)
    // Framework 6.1+ no longer falls back to local variable tables for parameter names.
    sourceSet("noparams", release = 21, parameters = false)
    // A WebFlux-only application of its own: Boot deduces REACTIVE from its classpath. Its own scan and goldens.
    sourceSet("reactive", release = 21, standalone = true)
    // A servlet application of its own holding the chain configurations Security refuses or that leave chains dead
    // (fixture.findings), so the main application is one Spring starts. Its own scan and goldens.
    sourceSet("findings", release = 21, standalone = true)
    // An application Spring refuses to start, one shape per class (fixture.startup): its own scan, read by
    // StartupRefusedTest, so the other applications stay ones Spring starts.
    sourceSet("startup", release = 21, standalone = true)
    // Chains handed to code the tracer doesn't follow, and kept lambdas (fixture.handoff). Its own scan, read by
    // HandoffTest only, so the authorization server it uses stays off the main application's classpath.
    sourceSet("handoff", release = 21, standalone = true)
    // WebSecurity customizers whose code no bean, or an unread bean, may run (fixture.ignores). Its own scan, read by
    // IgnoresDeadCodeTest only: an unread customizer bean would change the findings application's answers.
    sourceSet("ignores", release = 21, standalone = true)
    // A role hierarchy and a router whose chains are handed on (fixture.grammarreads). Its own scan, read by
    // GrammarReadsTest only, so the main application's answers don't move.
    sourceSet("grammarreads", release = 21, standalone = true)
    // Spring's choice of injected bean (fixture.beanparity): its own scan, read by BeanParityTest.
    sourceSet("beanparity", release = 21, standalone = true)
    // Call paths for the code built-in's reaches(a, b) (fixture.reach): its own scan, read by ReachesTest only, so the
    // main application's answers don't move.
    sourceSet("reach", release = 21, standalone = true)
    // Flow paths from endpoints to a repository through a cache (fixture.route): its own scan, so the main
    // application's answers don't move.
    sourceSet("route", release = 21, standalone = true)
    // The profiles the config files activate, as Boot binds them (fixture.profiles): its own scan, read by
    // EnvironmentTest only, so the main application's profiles don't move.
    sourceSet("profiles", release = 21, standalone = true)
    // An application whose config files activate no profile (fixture.profiles.fallback), so the fallback applies.
    sourceSet("fallbackprofiles", release = 21, standalone = true)
    // Config files read as Boot reads them (fixture.configfiles): encodings, file types and orders, YAML scalars.
    sourceSet("configfiles", release = 21, standalone = true)
    // A call chain of 1000 methods, longer than summaries nest on one Java stack, beside one of 3 (fixture.deep): its own
    // scan, read by DeepChainFlowTest and the executable's test only. Chain.java is generated (ChainSourcesTask).
    sourceSet("deep", release = 21, standalone = true)
    // Method security under @EnableMethodSecurity (fixture.methodadvice): its own scan, read by ProxiesTest only, so the
    // main application's answers don't move.
    sourceSet("methodadvice", release = 21, standalone = true)
    // Security chains built without HttpSecurity, and what chains do with requests no rule matches (fixture.chains): its own
    // scan, read by EndpointQueriesTest, so the main application's answers don't move.
    sourceSet("chains", release = 21, standalone = true)
    // Security beans whose conditions are off (fixture.conditionaldefaults): its own scan, read by SecurityDefaultsTest.
    sourceSet("conditionaldefaults", release = 21, standalone = true)
    // @Bean methods a configuration overrides without @Bean (fixture.overrides): its own scan, read by SecurityDefaultsTest
    // and EndpointQueriesTest, so the main application's answers don't move.
    sourceSet("overrides", release = 21, standalone = true)
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-webclient")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    // JdbcTemplate (a flow sink) and spring-tx (@Transactional), for fixture.proxies.
    implementation("org.springframework:spring-jdbc")

    "reactiveImplementation"("org.springframework.boot:spring-boot-starter-webflux")
    // WebFlux security for the reactive application's endpoints (fixture.webflux.security).
    "reactiveImplementation"("org.springframework.boot:spring-boot-starter-security")

    // The findings application (fixture.findings): MVC and Security only.
    "findingsImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "findingsImplementation"("org.springframework.boot:spring-boot-starter-security")

    // The startup application (fixture.startup): MVC and Security only.
    "startupImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "startupImplementation"("org.springframework.boot:spring-boot-starter-security")

    // The handoff application (fixture.handoff), with the authorization server whose defaults set a chain's matcher.
    "handoffImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "handoffImplementation"("org.springframework.boot:spring-boot-starter-security")
    "handoffImplementation"("org.springframework.security:spring-security-oauth2-authorization-server")

    // The ignores application (fixture.ignores), MVC and Security only.
    "ignoresImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "ignoresImplementation"("org.springframework.boot:spring-boot-starter-security")

    // The grammar reads application (fixture.grammarreads), MVC and Security only.
    "grammarreadsImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "grammarreadsImplementation"("org.springframework.boot:spring-boot-starter-security")
    // The bean parity application (fixture.beanparity): Spring's choice of injected bean in shapes easy to get wrong.
    // Its own scan, read by BeanParityTest only. The javax @Resource and @Inject, which Framework 7 doesn't process.
    "beanparityImplementation"("org.springframework.boot:spring-boot-starter")
    "beanparityImplementation"("javax.annotation:javax.annotation-api:1.3.2")
    "beanparityImplementation"("javax.inject:javax.inject:1")
    // The reach application (fixture.reach): MVC, and a RestClient for its outbound call.
    "reachImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "reachImplementation"("org.springframework.boot:spring-boot-starter-restclient")
    // The route application (fixture.route): MVC, Spring Data Commons for Repository; caching is in spring-context.
    "routeImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "routeImplementation"("org.springframework.data:spring-data-commons")
    // The profiles application (fixture.profiles): Boot's config data and nothing else.
    "profilesImplementation"("org.springframework.boot:spring-boot-starter")
    "fallbackprofilesImplementation"("org.springframework.boot:spring-boot-starter")
    "configfilesImplementation"("org.springframework.boot:spring-boot-starter")
    // The deep application (fixture.deep): MVC, Spring Data Commons for Repository.
    "deepImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "deepImplementation"("org.springframework.data:spring-data-commons")
    // The method security application (fixture.methodadvice): Security only.
    "methodadviceImplementation"("org.springframework.boot:spring-boot-starter-security")
    // The chains application (fixture.chains): MVC and Security only.
    "chainsImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "chainsImplementation"("org.springframework.boot:spring-boot-starter-security")
    // The conditional defaults application (fixture.conditionaldefaults): MVC and Security only.
    "conditionaldefaultsImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "conditionaldefaultsImplementation"("org.springframework.boot:spring-boot-starter-security")
    // The overrides application (fixture.overrides): MVC and Security only.
    "overridesImplementation"("org.springframework.boot:spring-boot-starter-webmvc")
    "overridesImplementation"("org.springframework.boot:spring-boot-starter-security")
}

// fixture.deep's Chain: 1000 calls one inside another, generated rather than written out.
val deepChain = tasks.register<bjteprobe.ChainSourcesTask>("deepChainSources") {
    packageName.set("fixture.deep")
    length.set(1000)
    output.set(layout.buildDirectory.dir("generated/sources/deepChain"))
}
sourceSets.named("deep") { java.srcDir(deepChain) }
