package fixture.webflux;

import org.springframework.web.bind.annotation.RestController;

/** Inherits ReactiveHiddenBase's mapped method through javac's visibility bridge: WebFlux maps GET /rx/hidden. */
@RestController
public class ReactiveHiddenController extends ReactiveHiddenBase {
}
