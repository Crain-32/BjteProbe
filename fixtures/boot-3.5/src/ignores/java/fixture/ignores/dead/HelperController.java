package fixture.ignores.dead;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The endpoints IgnoreHelpers' two ignores take. */
@RestController
public class HelperController {
    @GetMapping("/live-helper/status")
    String live() {
        return "up";
    }

    @GetMapping("/dead-helper/status")
    String dead() {
        return "up";
    }
}
