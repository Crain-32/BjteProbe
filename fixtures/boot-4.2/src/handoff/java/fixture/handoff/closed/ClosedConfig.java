package fixture.handoff.closed;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Library calls fail closed, a JDK model yields to an application override, and the shapes in which the JDK's own code
 * writes (shallow copies, {@code ConcurrentHashMap.keySet(V)}, an exception that carries a kept array, a library's
 * consumer). Every chain sets {@code /a/**}, then hands its pattern to code that, in the JDK, replaces it with
 * {@code /b/**} (the controls' code doesn't). The first three chains must have a trace: the classes below must not make
 * {@code Iterator#hasNext()} on the JDK's iterator read as {@link EndlessCursor}'s {@code true}, or the method's end
 * would never run. Every other one but the controls must not read as written, complete.
 */
@Configuration
public class ClosedConfig {
    /** A for-each over an immutable map's view writes into {@code p}: the JDK's iterator, not {@link EndlessCursor}. */
    @Bean
    @Order(51)
    SecurityFilterChain immutableValuesChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        for (String[] each : Map.of("k", p).values()) {
            each[0] = "/b/**";
        }
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** The same over {@code List.<String[]>of(p)} (its {@code of(E)} overload: a list of {@code p}). */
    @Bean
    @Order(52)
    SecurityFilterChain immutableListChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        for (String[] each : List.<String[]>of(p)) {
            each[0] = "/b/**";
        }
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** Control: the loop writes, but the chain's pattern is a constant. */
    @Bean
    @Order(53)
    SecurityFilterChain immutableValuesConstantChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        for (String[] each : Map.of("k", p).values()) {
            each[0] = "/b/**";
        }
        http.securityMatcher("/a/**");
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** {@link PathMap} overrides {@code values()}, which writes {@code p[0]}: the override runs, not the JDK's. */
    @Bean
    @Order(54)
    SecurityFilterChain overriddenValuesChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        PathMap paths = new PathMap(p);
        paths.values();
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A for-each over {@link PathIterable}, whose {@code iterator()} writes {@code p[0]}. */
    @Bean
    @Order(55)
    SecurityFilterChain overriddenIteratorChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        for (String each : new PathIterable(p)) {
            System.out.println(each);
        }
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** {@link PathList} overrides {@code get}, which writes {@code p[0]}. */
    @Bean
    @Order(56)
    SecurityFilterChain overriddenGetChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        PathList list = new PathList(p);
        list.add("x");
        list.get(0);
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A helper calls {@code values()} on a map it is given: the caller gives a {@link PathMap}. */
    @Bean
    @Order(57)
    SecurityFilterChain overrideThroughParameterChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        ClosedHelpers.count(new PathMap(p));
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** {@code new ArrayList<>(src)} is a shallow copy: its first element is {@code p}. */
    @Bean
    @Order(58)
    SecurityFilterChain copiedListChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        List<String[]> source = new ArrayList<>();
        source.add(p);
        new ArrayList<>(source).get(0)[0] = "/b/**";
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** {@code new HashMap<>(m)}: the copy's value is {@code p}. */
    @Bean
    @Order(59)
    SecurityFilterChain copiedMapChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        Map<String, String[]> source = new HashMap<>();
        source.put("k", p);
        new HashMap<>(source).get("k")[0] = "/b/**";
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A for-each over {@code new LinkedList<>(src)} writes into the holder {@code src} holds. */
    @Bean
    @Order(60)
    SecurityFilterChain copiedForEachChain(HttpSecurity http) throws Exception {
        PathsHolder holder = new PathsHolder();
        holder.path = "/a/**";
        List<PathsHolder> source = new ArrayList<>();
        source.add(holder);
        for (PathsHolder each : new LinkedList<>(source)) {
            each.path = "/b/**";
        }
        http.securityMatcher(holder.path);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** Control: a copy of strings, whose {@code set} doesn't touch the source. */
    @Bean
    @Order(61)
    SecurityFilterChain copiedStringsChain(HttpSecurity http) throws Exception {
        List<String> source = new ArrayList<>();
        source.add("/a/**");
        List<String> copy = new ArrayList<>(source);
        copy.set(0, "/b/**");
        http.securityMatcher(source.get(0));
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** {@code ConcurrentHashMap.keySet(V)}: {@code add("j")} puts {@code ("j", "/b/**")}. */
    @Bean
    @Order(62)
    SecurityFilterChain keySetDefaultChain(HttpSecurity http) throws Exception {
        ConcurrentHashMap<String, String> paths = new ConcurrentHashMap<>();
        paths.put("k", "/a/**");
        paths.keySet("/b/**").add("j");
        http.securityMatcher(paths.get("j"));
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** {@link ClosedHelpers#keepAndThrow} keeps its array in the holder and throws it: the handler writes it. */
    @Bean
    @Order(63)
    SecurityFilterChain thrownKeptChain(HttpSecurity http) throws Exception {
        PathsHolder holder = new PathsHolder();
        try {
            ClosedHelpers.keepAndThrow(holder);
        } catch (KeptThrown thrown) {
            thrown.paths[0] = "/b/**";
        }
        http.securityMatcher(holder.paths[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A library's consumer: {@link PathLogger} only reads, but the consumer may be any, the library's included. */
    @Bean
    @Order(64)
    SecurityFilterChain librarySinkChain(HttpSecurity http, ClosedLibrary library) throws Exception {
        String[] p = {"/a/**"};
        Consumer<String[]> sink = library.sink();
        sink.accept(p);
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** Control: {@link PathLogger} made here, which only reads. */
    @Bean
    @Order(65)
    SecurityFilterChain knownSinkChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        new PathLogger().accept(p);
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A lambda of an application interface may be the receiver, not only {@link KeepPaths}. */
    @Bean
    @Order(66)
    SecurityFilterChain lambdaReceiverChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        PathOp op = paths -> paths[0] = "/b/**";
        op.apply(p);
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** {@link PathCache} inherits {@code put}, which calls its {@code removeEldestEntry}. */
    @Bean
    @Order(67)
    SecurityFilterChain callbackChain(HttpSecurity http) throws Exception {
        String[] p = {"/a/**"};
        new PathCache(p).put("k", "v");
        http.securityMatcher(p[0]);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }
}
