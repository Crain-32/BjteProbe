package fixture.handoff.escapes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Escapes: a value a lambda or a call may change isn't fixed, and a chain written into an object the method didn't
 * allocate is handed at the write. Every chain sets {@code /a/**}, and {@link EscapeChains} sets {@code /b/**} on what
 * it is given. Each chain but the safe one must not read as written, complete: {@code /a/**} TRUE and "no {@code /b/**}
 * matcher" TRUE would be wrong where the lambda, the library or the code reading the field replaces or adds a pattern.
 * The safe chain must read as written.
 */
@Configuration
public class EscapesConfig {
    /** What {@link #staticChain} writes: any code may read it. */
    static HttpSecurity last;

    /** What {@link #registered()} also keeps: any code may reach the holder it returns. */
    static EscapeHolder registry;

    /** What {@link #fieldChain} writes: any of this object's methods may read it. */
    HttpSecurity http;

    /** A pattern element a lambda replaces, read from the array the method built. */
    @Bean
    @Order(21)
    SecurityFilterChain patternElementChain(HttpSecurity http) throws Exception {
        String[] paths = {"/a/**"};
        Runnable widen = () -> paths[0] = "/b/**";
        widen.run();
        http.securityMatcher(paths[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A list element a lambda replaces with {@code set}, read with {@code get}. */
    @Bean
    @Order(22)
    SecurityFilterChain patternListElementChain(HttpSecurity http) throws Exception {
        List<String> paths = new ArrayList<>();
        paths.add("/a/**");
        Runnable widen = () -> paths.set(0, "/b/**");
        widen.run();
        http.securityMatcher(paths.get(0));
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** Safe: a lambda that only reads the array; the element is what was written. */
    @Bean
    @Order(23)
    SecurityFilterChain patternElementReadChain(HttpSecurity http) throws Exception {
        String[] paths = {"/a/**"};
        Runnable log = () -> System.out.println(paths.length);
        log.run();
        http.securityMatcher(paths[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A holder the method is given, set with the chain, then handed to the library. */
    @Bean
    @Order(24)
    SecurityFilterChain givenHolderChain(HttpSecurity http, EscapeHolder holder, EscapeLibrary library) throws Exception {
        http.securityMatcher("/a/**");
        holder.setHttp(http);
        library.apply(holder);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A holder the method made, filled by a lambda that captured it: the lambda's own chain is written into it. */
    @Bean
    @Order(25)
    SecurityFilterChain lambdaFilledHolderChain(HttpSecurity http, EscapeLibrary library) throws Exception {
        http.securityMatcher("/a/**");
        EscapeHolder holder = new EscapeHolder();
        Runnable fill = () -> holder.setHttp(http);
        fill.run();
        library.apply(holder);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** The chain written into a field of {@code this} ("stored in a field"). */
    @Bean
    @Order(26)
    SecurityFilterChain fieldChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/a/**");
        this.http = http;
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** The chain written into a static field. */
    @Bean
    @Order(27)
    SecurityFilterChain staticChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/a/**");
        last = http;
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** The chain added to a {@code collect(Collectors.toList())} result, a mutable list, handed to the library. */
    @Bean
    @Order(28)
    SecurityFilterChain collectedChain(HttpSecurity http, EscapeLibrary library) throws Exception {
        http.securityMatcher("/a/**");
        List<Object> chains = Stream.of("x").collect(Collectors.toList());
        chains.add(http);
        library.all(chains);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** The chain added to a synchronized view of a list the method made, which writes through to it. */
    @Bean
    @Order(29)
    SecurityFilterChain synchronizedChain(HttpSecurity http, EscapeLibrary library) throws Exception {
        http.securityMatcher("/a/**");
        List<Object> chains = Collections.synchronizedList(new ArrayList<>());
        chains.add(http);
        library.all(chains);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** The chain written into a holder a callee made, and registered elsewhere. */
    @Bean
    @Order(30)
    SecurityFilterChain calleeHolderChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/a/**");
        EscapeHolder holder = registered();
        holder.http = http;
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    private static EscapeHolder registered() {
        EscapeHolder holder = new EscapeHolder();
        registry = holder;
        return holder;
    }
}
