package fixture.handlers;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseBody;
import reactor.core.publisher.Flux;

/** The ways a mapping is written: value or path, Spring 3's value and method, {"", "/"}, none, a composed annotation. */
@Controller
@RequestMapping("/forms")
public class MappingFormsController {
    @RequestMapping(value = "/spring3", method = RequestMethod.GET)
    @ResponseBody
    public String springThree() {
        return "spring3";
    }

    @RequestMapping(path = "/path", method = {RequestMethod.PUT, RequestMethod.PATCH})
    @ResponseBody
    public String pathAndMethods() {
        return "path";
    }

    @GetMapping(value = "/get-value")
    @ResponseBody
    public String getValue() {
        return "value";
    }

    @GetMapping(path = "/get-path")
    @ResponseBody
    public String getPath() {
        return "path";
    }

    /** The class's path, with and without a trailing slash, for any method. */
    @RequestMapping({"", "/"})
    @ResponseBody
    public String root() {
        return "root";
    }

    /** No path: the class's. */
    @PostMapping
    @ResponseBody
    public String post() {
        return "posted";
    }

    @JsonGet("/json")
    @ResponseBody
    public String json() {
        return "{}";
    }

    /** A stream of text, with no @ResponseBody: MVC's ReactiveTypeHandler writes it as the body all the same. */
    @GetMapping("/text-stream")
    public Flux<String> textStream() {
        return Flux.just("a", "b");
    }

    /** A stream of objects, with no @ResponseBody: a body only when the request accepts text/event-stream. */
    @GetMapping("/item-stream")
    public Flux<Item> itemStream() {
        return Flux.empty();
    }

    /** A view name: no body is written. */
    @GetMapping("/view")
    public String view() {
        return "forms";
    }
}
