package fixture.reach;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Handlers whose call graphs reaches(h.method, ..) walks: an outbound HTTP call three calls deep (fetch), an interface
 * with two bean candidates and a third implementation that is no bean (notify), a field set outside the constructor
 * (price), recursion (count), a lambda (each), a call with more implementations than the call resolution lists (tools),
 * native code on the way (checksum), and a handler that reaches nothing outbound (local).
 */
@RestController
public class ReachController {
    private final Notifier notifier;
    private final Directory directory;
    private final Toolbox toolbox;
    private Pricing pricing;

    public ReachController(Notifier notifier, Directory directory, Toolbox toolbox) {
        this.notifier = notifier;
        this.directory = directory;
        this.toolbox = toolbox;
        this.pricing = new FlatPricing();
    }

    /** Written outside the constructor: what pricing holds isn't known from how Spring makes the controller. */
    public void usePricing(Pricing pricing) {
        this.pricing = pricing;
    }

    @GetMapping("/reach/fetch")
    public String fetch(@RequestParam String id) {
        return directory.lookup(id);
    }

    @GetMapping("/reach/notify")
    public String notify(@RequestParam String message) {
        notifier.send(message);
        return "sent";
    }

    @GetMapping("/reach/price")
    public long price(@RequestParam int items) {
        return pricing.price(items);
    }

    @GetMapping("/reach/count")
    public long count(@RequestParam int n) {
        return Recursion.factorial(n) + (Recursion.even(n) ? 1 : 0);
    }

    @GetMapping("/reach/each")
    public String each(@RequestParam List<String> ids) {
        StringBuilder all = new StringBuilder();
        ids.forEach(id -> all.append(directory.lookup(id)));
        return all.toString();
    }

    @GetMapping("/reach/tools")
    public String tools(@RequestParam String what) {
        return toolbox.apply(Toolbox.pick(what), what);
    }

    @GetMapping("/reach/checksum")
    public long checksum(@RequestParam String text) {
        return Checksums.of(text);
    }

    @GetMapping("/reach/local")
    public String local(@RequestParam String text) {
        return text.trim();
    }
}
