package fixture.web;

import org.springframework.web.bind.annotation.RestController;

@RestController
public class GreetingApiController implements GreetingApi {
    @Override
    public String hello(String who) {
        return "Hello, " + who;
    }
}
