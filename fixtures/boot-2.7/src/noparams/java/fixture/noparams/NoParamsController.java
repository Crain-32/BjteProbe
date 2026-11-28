package fixture.noparams;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Compiled without -parameters: the class file names the parameters only in its local variable table, which Framework
 * 5.3 reads (LocalVariableTableParameterNameDiscoverer), so both bindings have a name.
 */
@RestController
public class NoParamsController {
    @GetMapping("/np/{id}")
    public String get(@PathVariable String id, @RequestParam String filter) {
        return id + filter;
    }
}
