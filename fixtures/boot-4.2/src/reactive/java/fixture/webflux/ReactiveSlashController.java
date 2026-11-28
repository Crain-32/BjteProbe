package fixture.webflux;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** A trailing-slash pair in WebFlux: Framework 5.3's PathPatternParser also matches /rx/slash/ for the first. */
@RestController
public class ReactiveSlashController {
    @GetMapping("/rx/slash")
    public String withoutSlash() {
        return "without";
    }

    @GetMapping("/rx/slash/")
    public String withSlash() {
        return "with";
    }
}
