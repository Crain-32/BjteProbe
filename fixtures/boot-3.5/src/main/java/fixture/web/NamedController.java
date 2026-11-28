package fixture.web;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Explicit values through aliases: RestController.value reaches Component.value; path mirrors value. */
@RestController("named")
@RequestMapping(path = "/named")
public class NamedController {
    @PostMapping(value = "/a", consumes = "application/json")
    public String create(String body) {
        return body;
    }
}
