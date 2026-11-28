package fixture.handoff.shapes;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Shapes of escape the heap and trace must follow: collections of arrays, collectors' functions, exceptions that carry
 * a value, a map's views. Every chain sets {@code /a/**}, then hands its pattern (or itself) to code that may replace
 * it with {@code /b/**}. Each but the controls must not read as written, complete ({@code /a/**} TRUE and "no
 * {@code /b/**} matcher" TRUE are wrong where that code writes); {@code thrownChain}'s catch isn't a chain.
 */
@Configuration
public class ShapesConfig {
    /** {@code List.of(p, q)} of two arrays is {@code of(E, E)}, a list of the arrays, given to a library. */
    @Bean
    @Order(31)
    SecurityFilterChain listOfArraysChain(HttpSecurity http, ShapesLibrary library) throws Exception {
        String[] p = {"/a/**"};
        String[] q = {"/c/**"};
        library.any(List.of(p, q));
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** The same, written through the list: {@code l.get(0)} is {@code p}. */
    @Bean
    @Order(32)
    SecurityFilterChain listOfArraysWrittenChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        String[] q = {"/c/**"};
        List<String[]> both = List.of(p, q);
        both.get(0)[0] = "/b/**";
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** {@code Set.of(p, q)}, given to a library. */
    @Bean
    @Order(33)
    SecurityFilterChain setOfArraysChain(HttpSecurity http, ShapesLibrary library) throws Exception {
        String[] p = {"/a/**"};
        String[] q = {"/c/**"};
        library.any(Set.of(p, q));
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** Control: {@code List.of(p)} is {@code of(E...)}, a list of {@code p}'s strings; reads as written. */
    @Bean
    @Order(34)
    SecurityFilterChain listOfVarargsChain(HttpSecurity http, ShapesLibrary library) throws Exception {
        String[] p = {"/a/**"};
        List<String> paths = List.of(p);
        library.any(paths);
        http.securityMatcher(paths.get(0));
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A collector's value mapper writes each element. */
    @Bean
    @Order(35)
    SecurityFilterChain toMapChain(HttpSecurity http) throws Exception {
        ShapeHolder holder = new ShapeHolder();
        holder.path = "/a/**";
        Stream.of(holder).collect(Collectors.toMap(each -> "k", each -> {
            each.path = "/b/**";
            return each;
        }));
        http.securityMatcher(holder.path);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** {@code groupingBy}'s classifier writes each element. */
    @Bean
    @Order(36)
    SecurityFilterChain groupingByChain(HttpSecurity http) throws Exception {
        ShapeHolder holder = new ShapeHolder();
        holder.path = "/a/**";
        Stream.of(holder).collect(Collectors.groupingBy(each -> {
            each.path = "/b/**";
            return "k";
        }));
        http.securityMatcher(holder.path);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** {@code collectingAndThen}'s finisher writes an element of the list it is given. */
    @Bean
    @Order(37)
    SecurityFilterChain collectingAndThenChain(HttpSecurity http) throws Exception {
        ShapeHolder holder = new ShapeHolder();
        holder.path = "/a/**";
        Stream.of(holder).collect(Collectors.collectingAndThen(Collectors.toList(), all -> {
            all.get(0).path = "/b/**";
            return all;
        }));
        http.securityMatcher(holder.path);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** Control: a collector whose functions only read; reads as written. */
    @Bean
    @Order(38)
    SecurityFilterChain collectorReadsChain(HttpSecurity http) throws Exception {
        ShapeHolder holder = new ShapeHolder();
        holder.path = "/a/**";
        Stream.of(holder).collect(Collectors.toMap(each -> "k", each -> each));
        http.securityMatcher(holder.path);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** An exception carries the array, and the handler writes into it. */
    @Bean
    @Order(39)
    SecurityFilterChain thrownArrayChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        try {
            throw new PathsThrown(p);
        } catch (PathsThrown thrown) {
            thrown.paths[0] = "/b/**";
        }
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** An exception carries the chain, and the handler configures it further: one {@code http}, both matchers. */
    @Bean
    @Order(40)
    SecurityFilterChain thrownChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/a/**");
        try {
            ChainThrown thrown = new ChainThrown();
            thrown.http = http;
            throw thrown;
        } catch (ChainThrown caught) {
            caught.http.securityMatcher("/b/**");
        }
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** An entry's {@code setValue} writes into the map. */
    @Bean
    @Order(41)
    SecurityFilterChain entrySetChain(HttpSecurity http) throws Exception {
        Map<String, String> paths = new HashMap<>();
        paths.put("k", "/a/**");
        for (Map.Entry<String, String> entry : paths.entrySet()) {
            entry.setValue("/b/**");
        }
        http.securityMatcher(paths.get("k"));
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** {@code values()} given to a library, which may replace the value through it. */
    @Bean
    @Order(42)
    SecurityFilterChain valuesGivenChain(HttpSecurity http, ShapesLibrary library) throws Exception {
        Map<String, String> paths = new HashMap<>();
        paths.put("k", "/a/**");
        library.any(paths.values());
        http.securityMatcher(paths.get("k"));
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** An iterator of {@code keySet()} removes the entry. */
    @Bean
    @Order(43)
    SecurityFilterChain keySetRemoveChain(HttpSecurity http) throws Exception {
        Map<String, String> paths = new HashMap<>();
        paths.put("k", "/a/**");
        Iterator<String> keys = paths.keySet().iterator();
        keys.next();
        keys.remove();
        http.securityMatcher(paths.get("k"));
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** Control: the views only read; reads as written. */
    @Bean
    @Order(44)
    SecurityFilterChain mapViewsReadChain(HttpSecurity http) throws Exception {
        Map<String, String> paths = new HashMap<>();
        paths.put("k", "/a/**");
        for (Map.Entry<String, String> entry : paths.entrySet()) {
            System.out.println(entry.getKey() + entry.getValue());
        }
        if (!paths.values().isEmpty() && paths.keySet().contains("k")) {
            http.securityMatcher(paths.get("k"));
        }
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }
}
