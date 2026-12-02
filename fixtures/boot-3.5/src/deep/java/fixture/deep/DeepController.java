package fixture.deep;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints serving an account's secret: through the generated chain of 1000 calls, through one of 3, and through a
 * recursion cycle of 8 methods.
 */
@RestController
public class DeepController {
    private final Chain chain;
    private final Loop loop;

    public DeepController(Chain chain, Loop loop) {
        this.chain = chain;
        this.loop = loop;
    }

    @GetMapping("/deep")
    public String deep(@RequestParam("id") Long id) {
        return chain.deep(id);
    }

    @GetMapping("/shallow")
    public String shallow(@RequestParam("id") Long id) {
        return chain.shallow(id);
    }

    @GetMapping("/loop")
    public String loop(@RequestParam("id") Long id, @RequestParam("n") int n) {
        return loop.l5(id, n);
    }
}
