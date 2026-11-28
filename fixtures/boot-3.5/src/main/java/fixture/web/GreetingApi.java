package fixture.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/** Mapping annotations on an interface: Spring finds them on the implementation's methods through the type hierarchy. */
public interface GreetingApi {
    @GetMapping("/hello/{who}")
    String hello(@PathVariable("who") String who);
}
