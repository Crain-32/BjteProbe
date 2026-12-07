package fixture.startup;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Framework 5.3 combines the class's {@code /cls/**} with the method's {@code /m} into {@code /cls/**}{@code /m}, which
 * PathPatternParser rejects; Framework 6.0 on combines them into {@code /cls/m} and starts.
 */
@RestController
@RequestMapping("/cls/**")
public class ClassWildcardController {
    @GetMapping("/m")
    public String m() {
        return "m";
    }
}
