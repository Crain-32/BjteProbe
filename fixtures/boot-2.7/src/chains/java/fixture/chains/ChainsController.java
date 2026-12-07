package fixture.chains;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ChainsController {
    @GetMapping("/open/x")
    public String open() {
        return "open";
    }

    /** Every HTTP method: only GET has a rule. */
    @RequestMapping("/api/a")
    public String apiA() {
        return "a";
    }

    /** No rule. */
    @GetMapping("/api/b")
    public String apiB() {
        return "b";
    }

    @GetMapping("/fielded/x")
    public String fieldedX() {
        return "fx";
    }

    @GetMapping("/fielded/y")
    public String fieldedY() {
        return "fy";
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
