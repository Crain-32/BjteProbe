package fixture.web;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/greetings")
public class GreetingController {
    @GetMapping("/{name}")
    public Greeting greet(@PathVariable String name) {
        return new Greeting("Hello, " + name);
    }

    @PostMapping
    public Greeting create(@Valid @RequestBody Greeting greeting) {
        return greeting;
    }
}
