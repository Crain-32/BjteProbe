package fixture.deep;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Two endpoints serving an account's secret: through the generated chain of 1000 calls, and through one of 3. */
@RestController
public class DeepController {
    private final Chain chain;

    public DeepController(Chain chain) {
        this.chain = chain;
    }

    @GetMapping("/deep")
    public String deep(@RequestParam("id") Long id) {
        return chain.deep(id);
    }

    @GetMapping("/shallow")
    public String shallow(@RequestParam("id") Long id) {
        return chain.shallow(id);
    }
}
