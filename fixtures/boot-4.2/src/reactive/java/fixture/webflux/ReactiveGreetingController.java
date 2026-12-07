package fixture.webflux;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** A reactive annotated controller: Mono and Flux bodies, a ResponseEntity inside a Mono, the exchange as a parameter. */
@RestController
@RequestMapping("/rx/greetings")
public class ReactiveGreetingController {
    @GetMapping("/{name}")
    public Mono<Greeting> greet(@PathVariable String name) {
        return Mono.just(new Greeting("Hello, " + name));
    }

    @GetMapping
    public Flux<Greeting> all() {
        return Flux.just(new Greeting("Hello"), new Greeting("Hi"));
    }

    @PostMapping
    public Mono<ResponseEntity<Greeting>> create(@RequestBody Mono<Greeting> body) {
        return body.map(ResponseEntity::ok);
    }

    @GetMapping("/trace")
    public Mono<String> trace(ServerWebExchange exchange, @RequestHeader("X-Trace") String trace,
            @CookieValue(name = "session", required = false) String session) {
        return Mono.just(exchange.getRequest().getPath() + " " + trace + " " + session);
    }

    @DeleteMapping("/{name}")
    public Mono<Void> delete(@PathVariable("name") String name) {
        return Mono.empty();
    }
}
