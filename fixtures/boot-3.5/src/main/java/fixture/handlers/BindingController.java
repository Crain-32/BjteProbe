package fixture.handlers;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.security.Principal;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Optional;
import java.util.SimpleTimeZone;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.MatrixVariable;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.SessionAttribute;
import org.springframework.web.multipart.MultipartFile;

/**
 * What Spring binds each parameter from: the binding annotations, and unannotated parameters by type. An unannotated
 * UUID is a model attribute through Framework 6.0 and a request parameter from 6.1, which made it a simple value type.
 */
@RestController
@RequestMapping("/bindings")
public class BindingController {
    @GetMapping("/{id}")
    public String read(@PathVariable String id, @RequestParam("q") String query, @RequestHeader("X-Trace") String trace,
            @CookieValue(name = "session", required = false) String session, @MatrixVariable(name = "v", pathVar = "id") String version,
            int page, Optional<String> sort, UUID token, Filter filter, Locale locale, Principal principal, HttpServletRequest request,
            HttpServletResponse response) {
        return id;
    }

    @PostMapping
    public String body(@RequestBody Item item, @ModelAttribute("extra") Filter extra) {
        return item.getName();
    }

    @PostMapping("/entity")
    public String entity(HttpEntity<String> entity) {
        return entity.getBody();
    }

    @PostMapping("/parts")
    public String parts(@RequestPart("file") MultipartFile file, MultipartFile other) {
        return file.getName();
    }

    /**
     * Zone types the request resolvers don't take: they compare Locale, TimeZone and ZoneId by identity, so a ZoneOffset
     * and a SimpleTimeZone fall to the catch-alls, a model attribute on Framework 5.3 and a request parameter from 6.1,
     * which made both simple value types. An exact ZoneId is the request's.
     */
    @GetMapping("/zones")
    public String zones(ZoneOffset offset, SimpleTimeZone timeZone, ZoneId zone) {
        return String.valueOf(offset);
    }

    @GetMapping("/attributes")
    public String attributes(@RequestAttribute("a") String a, @SessionAttribute(name = "s", required = false) String s,
            @Value("${fixture.feature}") String feature, Model model) {
        return a;
    }
}
