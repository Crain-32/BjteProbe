package fixture.handlers;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Handlers declared to return Object, in a @Controller: MVC picks the return value handler from the returned value's
 * class, so the ResponseEntity here is written as the body although the class has no @ResponseBody.
 */
@Controller
@RequestMapping("/object-responses")
public class ObjectResponsesController {
    @GetMapping("/entity")
    public Object entity() {
        return ResponseEntity.ok("entity-body");
    }
}
