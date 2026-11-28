package fixture.handlers;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import org.springframework.http.HttpEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** What each return type writes as the body: the wrappers Spring's return value handlers unwrap. */
@RestController
@RequestMapping("/responses")
public class ResponsesController {
    @GetMapping("/plain")
    public Item plain() {
        return new Item();
    }

    @GetMapping("/entity")
    public ResponseEntity<Item> entity() {
        return ResponseEntity.ok(new Item());
    }

    @GetMapping("/http-entity")
    public HttpEntity<String> httpEntity() {
        return new HttpEntity<>("body");
    }

    @GetMapping("/wildcard")
    public ResponseEntity<?> wildcard() {
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/optional")
    public Optional<Item> optional() {
        return Optional.empty();
    }

    @GetMapping("/callable")
    public Callable<Item> callable() {
        return Item::new;
    }

    @GetMapping("/deferred")
    public DeferredResult<ResponseEntity<Item>> deferred() {
        return new DeferredResult<>();
    }

    @GetMapping("/future")
    public CompletableFuture<Item> future() {
        return CompletableFuture.completedFuture(new Item());
    }

    @GetMapping("/mono")
    public Mono<Item> mono() {
        return Mono.just(new Item());
    }

    @GetMapping("/flux")
    public Flux<Item> flux() {
        return Flux.just(new Item());
    }

    @GetMapping("/list")
    public List<Item> list() {
        return List.of();
    }

    @GetMapping("/nothing")
    public void nothing() {
    }
}
