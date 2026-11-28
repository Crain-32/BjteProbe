package fixture.reactive;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/** A reactive method guarded by @PreAuthorize. */
@Service
public class ReactiveReportService {
    @PreAuthorize("hasRole('ADMIN')")
    public Mono<String> report(String id) {
        return Mono.just(id);
    }
}
