package fixture.handlers;

import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/** A @Component with a type-level @RequestMapping and no @Controller: a handler in Framework 5.3, not from 6.0. */
@Component
@ResponseBody
@RequestMapping("/component-only")
public class ComponentOnlyHandler {
    @GetMapping("/ping")
    public String ping() {
        return "pong";
    }
}
