package fixture.handlers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** Mappings on an interface, the class's and the methods', which its implementation inherits through the type hierarchy. */
@RequestMapping("/catalog")
public interface CatalogApi {
    @GetMapping("/items/{id}")
    Item item(@PathVariable("id") String id);

    @PostMapping("/items")
    Item add(@RequestBody Item item);
}
