package fixture.handlers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * Conditions on the class and on its methods: the methods are a union (GET from the class), params and headers both,
 * consumes and produces the method's where it has them, and (Framework 7) an API version.
 */
@RestController
@RequestMapping(path = "/conditions", method = RequestMethod.GET, headers = "X-Api=1", produces = "application/json")
public class ConditionsController {
    @RequestMapping("/plain")
    public String plain() {
        return "plain";
    }

    @PostMapping(path = "/post", consumes = "application/json", params = "mode=full")
    public String post() {
        return "post";
    }

    @GetMapping(path = "/xml", produces = "application/xml")
    public String xml() {
        return "<xml/>";
    }

    /** Framework 7's API version condition. */
    @GetMapping(path = "/versioned", version = "1.1")
    public String versioned() {
        return "1.1";
    }
}
