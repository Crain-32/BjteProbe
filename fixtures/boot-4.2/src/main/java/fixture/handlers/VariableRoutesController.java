package fixture.handlers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Variables, a variable with a regex, ** and {*rest}: two overlapping routes, one more specific. */
@RestController
@RequestMapping("/vars")
public class VariableRoutesController {
    @GetMapping("/{id}")
    public String byId(@PathVariable String id) {
        return id;
    }

    @GetMapping("/{id:[0-9]+}/detail")
    public String detail(@PathVariable String id) {
        return id;
    }

    @GetMapping("/files/**")
    public String files() {
        return "files";
    }

    @GetMapping("/files/{*rest}")
    public String rest(@PathVariable String rest) {
        return rest;
    }
}
