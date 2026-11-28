package fixture.annotations;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ApiRoute(path = "/api")
public class ConventionController {
    @GetMapping("/status")
    public String status() {
        return "ok";
    }
}
