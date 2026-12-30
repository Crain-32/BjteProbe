package fixture.overrides;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OverridesController {
    @GetMapping("/open/x")
    public String open() {
        return "open";
    }

    @GetMapping("/base/x")
    public String base() {
        return "base";
    }

    @GetMapping("/api/a")
    public String apiA() {
        return "a";
    }

    @GetMapping("/custom/x")
    public String custom() {
        return "custom";
    }

    @GetMapping("/other")
    public String other() {
        return "other";
    }
}
