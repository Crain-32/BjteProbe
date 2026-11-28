package fixture.ignores.domains;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Handlers whose arguments and results Jackson and the data binder make and read. */
@RestController
public class DomainsController {
    @PostMapping("/domains/setter")
    public int setter(@RequestBody SetterBody body) {
        return 1;
    }

    @PostMapping("/domains/getter")
    public GetterBody getter(@RequestBody GetterBody body) {
        return body;
    }

    @PostMapping("/domains/record")
    public RecordBody record(@RequestBody RecordBody body) {
        return body;
    }

    @GetMapping("/domains/form")
    public int form(FormBody form) {
        return 1;
    }

    @PostMapping("/domains/list")
    public int list(@RequestBody List<ListItem> items) {
        return items.size();
    }

    @PostMapping("/domains/nested")
    public int nested(@RequestBody NestedOuter outer) {
        return 1;
    }

    @GetMapping("/domains/codec")
    public CodecBody codec() {
        return new CodecBody();
    }

    @PostMapping("/domains/creator")
    public int creator(@RequestBody CreatorBody body) {
        return 1;
    }
}
