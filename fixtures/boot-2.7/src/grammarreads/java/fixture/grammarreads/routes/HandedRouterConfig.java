package fixture.grammarreads.routes;

import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * A router builder handed to {@code List#add} between its two routes, so the {@code webMvcFn} chain is partial and so
 * is {@code handler}. A statement that reads {@code handler} must show the chain's {@code TRACE_HANDED}, whatever its
 * own {@code trace} reads.
 */
@Configuration
public class HandedRouterConfig {
    static final List<Object> SINK = new ArrayList<>();

    @Bean
    RouterFunction<ServerResponse> routes() {
        RouterFunctions.Builder builder = RouterFunctions.route();
        builder.GET("/r/a", request -> ServerResponse.ok().build());
        SINK.add(builder);
        builder.GET("/r/b", request -> ServerResponse.ok().build());
        return builder.build();
    }
}
