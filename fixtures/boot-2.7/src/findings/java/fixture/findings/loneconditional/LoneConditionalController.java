package fixture.findings.loneconditional;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The endpoints LoneConditionalConfig's customizer and chain take, only under the "dev" profile. */
@RestController
public class LoneConditionalController {
    @GetMapping("/lone-ignored/status")
    String ignored() {
        return "up";
    }

    @GetMapping("/lone-chain/status")
    String chain() {
        return "up";
    }
}
