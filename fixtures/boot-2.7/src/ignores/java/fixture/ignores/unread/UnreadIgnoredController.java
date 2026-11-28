package fixture.ignores.unread;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The endpoint IgnoreX's ignore takes, if a bean runs it. */
@RestController
public class UnreadIgnoredController {
    @GetMapping("/unread-ignored/status")
    String status() {
        return "up";
    }
}
