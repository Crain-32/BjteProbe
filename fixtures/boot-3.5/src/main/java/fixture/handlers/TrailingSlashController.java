package fixture.handlers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A trailing-slash pair: /slash/a and /slash/a/ are two mappings. With Framework 5.3's trailing-slash matching the first
 * also answers /slash/a/, so the two overlap; from 6.0 they don't.
 */
@RestController
@RequestMapping("/slash")
public class TrailingSlashController {
    @GetMapping("/a")
    public String withoutSlash() {
        return "without";
    }

    @GetMapping("/a/")
    public String withSlash() {
        return "with";
    }
}
