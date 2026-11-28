package fixture.ignores.domains;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** /domains-nest/** is ignored by a customizer in an imported configuration's nested class; /domains-dead/** by a helper nothing calls. */
@RestController
public class DomainsIgnoredController {
    @GetMapping("/domains-nest/status")
    public String nest() {
        return "up";
    }

    @GetMapping("/domains-dead/status")
    public String dead() {
        return "up";
    }
}
