package fixture.handlers;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.servlet.ModelAndView;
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

    /**
     * A status with a reason: MVC sends it as an error before any return value handler, so the Item isn't written.
     */
    @PostMapping("/reason")
    @ResponseStatus(code = HttpStatus.CREATED, reason = "made")
    public Item reason() {
        return new Item();
    }

    /** A status alone: the Item is the body. */
    @PostMapping("/created")
    @ResponseStatus(HttpStatus.CREATED)
    public Item created() {
        return new Item();
    }

    /** Declared Object: the ModelAndView it returns is a view (a redirect), not a body, although the class is a @RestController. */
    @GetMapping("/object-view")
    public Object objectView() {
        return new ModelAndView("redirect:/responses/plain");
    }

    @GetMapping("/nothing")
    public void nothing() {
    }
}
