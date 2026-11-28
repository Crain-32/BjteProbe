package fixture.handoff.held;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Held chains: a mutable object that holds a chain's HttpSecurity, filled after it was made, and handed to code the
 * tracer doesn't follow. {@link ChainLibrary} sets {@code /b/**} on what it is given. A tracer that only looks at what
 * an object was made with reads each chain as {@code /a/**} alone, complete, and "no {@code /b/**} matcher" as a wrong
 * TRUE. The last two chains are lists and arrays of patterns, which must read as not fixed.
 */
@Configuration
public class HeldConfig {
    /** A mutable list filled with {@code add(http)} before anything was called on it, handed to an interface call. */
    @Bean
    @Order(11)
    SecurityFilterChain listChain(HttpSecurity http, ChainLibrary library) throws Exception {
        List<HttpSecurity> chains = new ArrayList<>();
        chains.add(http);
        library.configureAll(chains);
        http.antMatcher("/a/**");
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A mutable map filled with {@code put(.., http)}, handed to an interface call. */
    @Bean
    @Order(12)
    SecurityFilterChain mapChain(HttpSecurity http, ChainLibrary library) throws Exception {
        Map<String, HttpSecurity> chains = new HashMap<>();
        chains.put("api", http);
        library.configureEach(chains);
        http.antMatcher("/a/**");
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A holder set with a setter, after the chain's matcher, handed on. The setter is followed, and does nothing to the chain. */
    @Bean
    @Order(13)
    SecurityFilterChain setterChain(HttpSecurity http, ChainLibrary library) throws Exception {
        http.antMatcher("/a/**");
        ChainHolder holder = new ChainHolder();
        holder.setHttp(http);
        library.apply(holder);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A holder whose field is written directly, handed on. */
    @Bean
    @Order(14)
    SecurityFilterChain fieldChain(HttpSecurity http, ChainLibrary library) throws Exception {
        http.antMatcher("/a/**");
        ChainHolder holder = new ChainHolder();
        holder.http = http;
        library.apply(holder);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A list holding the chain, captured by a lambda given to a kept call ({@code requiresChannel}), which hands it on. */
    @Bean
    @Order(15)
    SecurityFilterChain capturedListChain(HttpSecurity http, ChainLibrary library) throws Exception {
        List<HttpSecurity> chains = new ArrayList<>();
        chains.add(http);
        http.antMatcher("/a/**").requiresChannel(channel -> library.configureAll(chains));
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A holder that holds the list that holds the chain (through another holder), handed on. */
    @Bean
    @Order(16)
    @SuppressWarnings("unchecked")
    SecurityFilterChain nestedChain(HttpSecurity http, ChainLibrary library) throws Exception {
        http.antMatcher("/a/**");
        ChainHolder inner = new ChainHolder();
        inner.setHttp(http);
        List<ChainHolder> holders = new ArrayList<>();
        holders.add(inner);
        Map<String, Object> outer = new HashMap<>();
        outer.put("holders", holders);
        library.apply(new ChainHolder() {
            @Override
            public HttpSecurity getHttp() {
                return ((List<ChainHolder>) outer.get("holders")).get(0).getHttp();
            }
        });
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** Read safely: a list of patterns a lambda adds to, then given to the chain's matcher. Its patterns aren't fixed. */
    @Bean
    @Order(17)
    SecurityFilterChain patternListChain(HttpSecurity http) throws Exception {
        List<String> patterns = new ArrayList<>();
        patterns.add("/a/**");
        Runnable more = () -> patterns.add("/b/**");
        more.run();
        http.requestMatchers(matchers -> matchers.antMatchers(patterns.toArray(String[]::new)));
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** Read safely: an array of patterns captured by a lambda that writes into it, then given to {@code antMatchers(..)}. */
    @Bean
    @Order(18)
    SecurityFilterChain patternArrayChain(HttpSecurity http) throws Exception {
        String[] paths = {"/a/**"};
        Runnable widen = () -> paths[0] = "/b/**";
        widen.run();
        http.requestMatchers(matchers -> matchers.antMatchers(paths));
        http.authorizeHttpRequests(auth -> auth.antMatchers(paths).authenticated().anyRequest().permitAll());
        return http.build();
    }

    /** Read safely: the same array given to the chain's matcher in the method that builds it, not through a lambda. */
    @Bean
    @Order(19)
    SecurityFilterChain patternArrayDirectChain(HttpSecurity http) throws Exception {
        String[] paths = {"/a/**"};
        Runnable widen = () -> paths[0] = "/b/**";
        widen.run();
        http.requestMatchers().antMatchers(paths);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** An array a helper builds and returns, which a lambda writes into, given to the chain's matcher. */
    @Bean
    @Order(20)
    SecurityFilterChain patternHelperArrayChain(HttpSecurity http) throws Exception {
        String[] paths = paths();
        Runnable widen = () -> paths[0] = "/b/**";
        widen.run();
        http.requestMatchers().antMatchers(paths);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    private static String[] paths() {
        return new String[] {"/a/**"};
    }
}
