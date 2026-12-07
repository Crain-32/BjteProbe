package fixture.handlers;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/** A generic interface mapping, which SubmitController implements with a method it inherits from SubmitBase. */
public interface SubmitApi<T> {
    @PostMapping("/submit")
    String submit(@RequestBody T body);
}
