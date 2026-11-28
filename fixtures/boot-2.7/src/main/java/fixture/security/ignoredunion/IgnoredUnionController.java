package fixture.security.ignoredunion;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** An endpoint two ignores take only together: its mapping answers GET and HEAD, each ignored by a customizer of its own. */
@RestController
public class IgnoredUnionController {
    @GetMapping("/ignored-union/status")
    public String status() {
        return "up";
    }
}
