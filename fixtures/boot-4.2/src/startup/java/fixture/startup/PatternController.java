package fixture.startup;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Mappings PathPatternParser rejects when Spring registers them, which stops the application on every generation
 * (PatternParseException: No more pattern data allowed after {*...} or ** pattern element): {@code **} or a capture
 * of the rest before the end of a pattern. A {@code **} at the end is accepted.
 */
@RestController
public class PatternController {
    @GetMapping("/a/**/b")
    public String midDoubleWildcard() {
        return "a-b";
    }

    @GetMapping("/r/{*rest}/x")
    public String midCapture() {
        return "r-x";
    }

    @GetMapping("/fine/**")
    public String trailingDoubleWildcard() {
        return "fine";
    }
}
