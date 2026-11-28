/**
 * Code a library Spring brings in runs by reflection, which {@code ignoreDeadCode} must not call dead; each library's
 * rule lives in its own domain, which the {@code spring} domain includes. Each case {@code X} runs {@code Makes.x()},
 * which does {@code new Target(new XPort()).run()}; {@code Target#run()}'s targets say which cases
 * {@code ignoreDeadCode} keeps. Jackson binds a handler's {@code @RequestBody} and response (setters, getters, record
 * accessors, a type in a generic signature, a field's type, a {@code @JsonCreator} factory, a Jackson component's
 * nested serializer); the data binder a form; the Boot binder a {@code @ConfigurationProperties} class's nested
 * property and a {@code @ConfigurationPropertiesScan}'s class; a lambda of an application interface reaches its default
 * method; and Spring makes an imported configuration's nested configuration, a class an imported config file names, and
 * a namespace handler {@code META-INF/spring.handlers} names.
 * {@code DomainsIgnoredController#nest()} is ignored by a {@code @Bean} lambda in an imported configuration's nested
 * class, {@code #dead()} by a helper nothing calls. Classes Spring mustn't find by scanning are in
 * {@code fixture.domainsextra}. Scanned alone and with the rest of the ignores application
 * ({@code LiveDomainsFixtureTest}). Compiled, never run.
 */
package fixture.ignores.domains;
