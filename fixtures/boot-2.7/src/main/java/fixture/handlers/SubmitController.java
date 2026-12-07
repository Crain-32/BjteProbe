package fixture.handlers;

import org.springframework.web.bind.annotation.RestController;

/**
 * Implements {@code SubmitApi<String>} with SubmitBase's submit(String). javac writes the bridge submit(Object), which
 * Spring maps through the interface's mapping (POST /submit), invoking SubmitBase#submit, whose parameter takes the
 * interface's {@code @RequestBody}.
 */
@RestController
public class SubmitController extends SubmitBase implements SubmitApi<String> {
}
