package fixture.webflux;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import reactor.core.publisher.Mono;

/** A plain @Controller: one method writes its body (@ResponseBody), the other names a view. */
@Controller
public class ReactivePageController {
    @GetMapping("/rx/page")
    @ResponseBody
    public Mono<String> page() {
        return Mono.just("page");
    }

    /**
     * A mapping with no path and no class mapping: "" alone through Framework 6.0.9, "" and "/" from 6.0.10 (WebFlux as
     * MVC).
     */
    @GetMapping
    @ResponseBody
    public Mono<String> home() {
        return Mono.just("home");
    }

    @GetMapping("/rx/view")
    public String view() {
        return "view";
    }
}
