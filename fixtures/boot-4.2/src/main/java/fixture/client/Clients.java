package fixture.client;

import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** RestTemplate and RestTemplateBuilder are deprecated for removal in Framework 7.1 / Boot 4.2; still in use. */
@Component
@SuppressWarnings("removal")
public class Clients {
    private final RestTemplate restTemplate;
    private final WebClient webClient;
    private final RestClient restClient;

    public Clients(RestTemplateBuilder restTemplateBuilder, WebClient.Builder webClientBuilder,
            RestClient.Builder restClientBuilder) {
        this.restTemplate = restTemplateBuilder.rootUri("http://users-service").build();
        this.webClient = webClientBuilder.baseUrl("http://orders-service").build();
        this.restClient = restClientBuilder.baseUrl("http://billing-service").build();
    }

    public String user(String id) {
        return restTemplate.getForObject("/users/{id}", String.class, id);
    }

    /** The URL depends on a branch: dataflow should see both hosts, not give up. */
    public String account(String id, boolean internal) {
        String host = internal ? "http://accounts.internal" : "https://accounts.example.com";
        return restTemplate.getForObject(host + "/accounts/" + id, String.class);
    }

    public Mono<String> order(String id) {
        return webClient.get().uri("/orders/{id}", id).retrieve().bodyToMono(String.class);
    }

    public String invoice(String id) {
        return restClient.get().uri("/invoices/{id}", id).retrieve().body(String.class);
    }
}
