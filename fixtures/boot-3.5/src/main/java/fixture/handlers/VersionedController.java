package fixture.handlers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Prefixed by HandlerPathConfig: its mapping is /v1/stock. */
@RestController
@VersionOne
@RequestMapping("/stock")
public class VersionedController {
    @GetMapping
    public int stock() {
        return 3;
    }
}
