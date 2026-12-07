package fixture.handlers;

import org.springframework.web.bind.annotation.RestController;

/** Inherits HiddenBase's mapped methods through javac's visibility bridges: Spring maps GET /hidden and /hidden/{id}. */
@RestController
public class HiddenBaseController extends HiddenBase {
}
