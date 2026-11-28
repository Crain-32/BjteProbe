package fixture.reactive;

import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** A custom ServerWebExchangeMatcher: what it matches isn't a path pattern. */
public class InternalNetworkMatcher implements ServerWebExchangeMatcher {
    @Override
    public Mono<MatchResult> matches(ServerWebExchange exchange) {
        return exchange.getRequest().getHeaders().getFirst("X-Internal") != null ? MatchResult.match() : MatchResult.notMatch();
    }
}
