package fixture.handlers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Placeholders in mapping paths, which Spring resolves at startup: one with a default, one the config files set
 * (fixture.feature is "off", and "on" under the legacy profile in Boot 2.7 and 4.2's files).
 */
@RestController
@RequestMapping("${fixture.handlers.base:/ph}")
public class PlaceholderController {
    @GetMapping("/items")
    public String items() {
        return "items";
    }

    @GetMapping("/features/${fixture.feature}")
    public String feature() {
        return "feature";
    }
}
