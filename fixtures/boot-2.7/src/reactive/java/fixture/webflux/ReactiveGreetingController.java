package fixture.webflux;

import java.time.ZoneId;
import java.time.ZoneOffset;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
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

    /** A ZoneOffset isn't the request's (ServerWebExchangeMethodArgumentResolver takes ZoneId by identity); a ZoneId is. */
    @GetMapping("/zones")
    public Mono<String> zones(ZoneOffset offset, ZoneId zone) {
        return Mono.just(String.valueOf(offset));
    }

    /** WebFlux reads @ResponseStatus's status alone: the greeting is the body, reason or not. */
    @PostMapping("/reason")
    @ResponseStatus(code = HttpStatus.CREATED, reason = "made")
    public Mono<Greeting> reason() {
        return Mono.just(new Greeting("made"));
    }

    /** Declared Object: ResponseEntityResultHandler reads the value's class, so headers alone would write no body. */
    @GetMapping("/object")
    public Object object() {
        return ResponseEntity.accepted().body("accepted");
    }

    @DeleteMapping("/{name}")
    public Mono<Void> delete(@PathVariable("name") String name) {
        return Mono.empty();
    }
}
