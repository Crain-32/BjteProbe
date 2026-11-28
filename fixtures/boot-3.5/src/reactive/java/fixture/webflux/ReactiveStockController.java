package fixture.webflux;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Prefixed by ReactivePathConfig: its mapping is /rx-api/stock. */
@RestController
@ReactiveApi
public class ReactiveStockController {
    @GetMapping("/stock")
    public Mono<Integer> stock() {
        return Mono.just(3);
    }
}
