package fixture.reach;

import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** The outbound HTTP call, through a RestClient the builder makes. */
@Component
public class Gateway {
    private final RestClient rest;

    public Gateway(RestClient.Builder builder) {
        this.rest = builder.baseUrl("http://users-service").build();
    }

    public String call(String path) {
        return rest.get().uri(path).retrieve().body(String.class);
    }
}
