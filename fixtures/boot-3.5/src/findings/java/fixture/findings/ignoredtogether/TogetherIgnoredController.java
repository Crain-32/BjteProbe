package fixture.findings.ignoredtogether;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The endpoint TogetherIgnoredConfig's two "dev" customizers ignore only together: GET and HEAD. */
@RestController
public class TogetherIgnoredController {
    @GetMapping("/together-ignored/status")
    String status() {
        return "up";
    }
}
