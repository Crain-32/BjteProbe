package fixture.handlers;

import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * An abstract base controller: a concrete mapped method its subclasses inherit, and abstract mapped methods they
 * implement, one generic (its erasure takes Object, so javac writes a bridge in the subclass). Its parameters'
 * annotations reach the implementations from Framework 6.1.3 (superclass parameter annotations); before, only an
 * interface's did.
 */
public abstract class AbstractListController<T> {
    @GetMapping("/list")
    public List<T> list() {
        return List.of();
    }

    @GetMapping("/{id}")
    public abstract T one(@PathVariable("id") String id);

    @PostMapping
    public abstract T save(@RequestBody T body);

    /**
     * A protected mapped method: its parameter's @PathVariable reaches the override only from Framework 6.2.11, which
     * reads a superclass's declared methods (6.1.3 to 6.2.10 read its public ones).
     */
    @DeleteMapping("/{id}")
    protected abstract String remove(@PathVariable("id") String id);

    /**
     * A concrete generic mapped method a subclass overrides with its own type: Spring reaches it through the subclass's
     * bridge, so the override alone is mapped, once.
     */
    @PutMapping("/{id}")
    public T replace(@PathVariable("id") String id, @RequestBody T body) {
        return body;
    }
}
