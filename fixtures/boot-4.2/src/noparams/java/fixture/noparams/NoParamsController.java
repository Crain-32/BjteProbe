package fixture.noparams;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Compiled without -parameters: Framework 7 cannot name the path variable from the class file. */
@RestController
public class NoParamsController {
    @GetMapping("/np/{id}")
    public String get(@PathVariable String id) {
        return id;
    }
}
