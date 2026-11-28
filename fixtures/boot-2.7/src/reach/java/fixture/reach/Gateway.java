package fixture.reach;

import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

/** The outbound HTTP call, through a RestTemplate the builder makes. */
@Component
public class Gateway {
    private final RestTemplate rest;

    public Gateway(RestTemplateBuilder builder) {
        this.rest = builder.rootUri("http://users-service").build();
    }

    public String call(String path) {
        return rest.getForObject(path, String.class);
    }
}
