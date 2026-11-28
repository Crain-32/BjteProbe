package fixture.ignores.live;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class LiveIgnoredController {
    @GetMapping("/live-registered/status")
    public String registered() {
        return "up";
    }

    @GetMapping("/live-selected/status")
    public String selected() {
        return "up";
    }

    @GetMapping("/live-context/status")
    public String context() {
        return "up";
    }

    @GetMapping("/live-extra/status")
    public String extra() {
        return "up";
    }

    @GetMapping("/live-reflected/status")
    public String reflected() {
        return "up";
    }

    @GetMapping("/live-dead/status")
    public String dead() {
        return "up";
    }
}
