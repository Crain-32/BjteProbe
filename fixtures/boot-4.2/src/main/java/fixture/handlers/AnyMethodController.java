package fixture.handlers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** No class mapping: a mapping for any HTTP method, and a GET mapping with no path at all. */
@RestController
public class AnyMethodController {
    @RequestMapping("/any")
    public String any() {
        return "any";
    }

    /** Spring's empty mapping: "" in Framework 5.3, "" and "/" from 6.0.10 (MVC). */
    @GetMapping
    public String root() {
        return "root";
    }
}
