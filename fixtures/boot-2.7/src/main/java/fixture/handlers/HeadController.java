package fixture.handlers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/** A GET mapping also answers HEAD; an explicit HEAD mapping of the same path is the more specific for HEAD. */
@RestController
public class HeadController {
    @GetMapping("/head/page")
    public String page() {
        return "page";
    }

    @RequestMapping(path = "/head/page", method = RequestMethod.HEAD)
    public String head() {
        return "";
    }
}
