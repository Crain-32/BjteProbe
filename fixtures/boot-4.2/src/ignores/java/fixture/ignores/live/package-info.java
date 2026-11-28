/**
 * Classes Spring makes by a class literal, a name, an annotation or a registration file, which {@code ignoreDeadCode}
 * must not call dead; the code-contributor SPI and the spring domain's generic provider keep them live. Each case
 * {@code X} runs {@code Makes.x()}, which does {@code new Target(new XPort()).run()}; {@code Target#run()}'s targets
 * say which cases {@code ignoreDeadCode} keeps. Each ignore case is a customizer that ignores {@code /live-x/**};
 * {@code LiveIgnoredController} has an endpoint under each. Scanned alone and with the rest of the ignores application
 * (LiveCodeContributorTest). Compiled, never run.
 */
package fixture.ignores.live;
