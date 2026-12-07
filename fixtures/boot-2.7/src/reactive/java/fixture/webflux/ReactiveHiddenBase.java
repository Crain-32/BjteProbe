package fixture.webflux;

import org.springframework.web.bind.annotation.GetMapping;
import reactor.core.publisher.Mono;

/** A package-private base class with a public mapped method, reached through javac's visibility bridge in a subclass. */
abstract class ReactiveHiddenBase {
    @GetMapping("/rx/hidden")
    public Mono<String> hidden() {
        return Mono.just("hidden");
    }
}
