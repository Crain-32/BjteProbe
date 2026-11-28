package fixture.handlers.internal;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** In the package HandlerPathConfig prefixes with /internal. */
@RestController
public class InternalController {
    @GetMapping("/health")
    public String health() {
        return "up";
    }
}
