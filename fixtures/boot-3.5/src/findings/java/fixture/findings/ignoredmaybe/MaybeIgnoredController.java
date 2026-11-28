package fixture.findings.ignoredmaybe;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** An endpoint whose GET is ignored for sure and whose HEAD only under a profile. */
@RestController
public class MaybeIgnoredController {
    @GetMapping("/maybe-ignored/status")
    String status() {
        return "up";
    }
}
