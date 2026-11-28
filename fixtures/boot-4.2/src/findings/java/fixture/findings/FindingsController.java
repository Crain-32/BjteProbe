package fixture.findings;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** An endpoint under each chain's securityMatcher, and one outside them all. */
@RestController
public class FindingsController {
    @GetMapping("/admin/users")
    String users() {
        return "users";
    }

    @GetMapping("/open/page")
    String page() {
        return "page";
    }

    @GetMapping("/open/admin/stats")
    String stats() {
        return "stats";
    }

    @GetMapping("/reports/daily")
    String daily() {
        return "daily";
    }

    @GetMapping("/audit/log")
    String log() {
        return "log";
    }

    @GetMapping("/home")
    String home() {
        return "home";
    }
}
