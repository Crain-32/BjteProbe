package fixture.handlers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * A package-private base class whose public methods carry mappings. javac writes a public bridge for each in the public
 * subclass HiddenBaseController (a visibility bridge, of the same signature), which Spring maps, invoking these methods.
 */
abstract class HiddenBase {
    @GetMapping("/hidden")
    public String hidden() {
        return "hidden";
    }

    @GetMapping("/hidden/{id}")
    public String hiddenItem(@PathVariable("id") String id) {
        return id;
    }
}
