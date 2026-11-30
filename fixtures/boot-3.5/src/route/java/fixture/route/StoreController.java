package fixture.route;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** An endpoint whose data comes from a repository method Spring Data declares, behind a cache. */
@RestController
public class StoreController {
    private final StoreService service;

    public StoreController(StoreService service) {
        this.service = service;
    }

    @GetMapping("/stored/{id}")
    public Order stored(@PathVariable("id") Long id) {
        return service.stored(id);
    }
}
