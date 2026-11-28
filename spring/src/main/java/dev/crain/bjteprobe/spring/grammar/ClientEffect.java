package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import java.util.List;
import java.util.Optional;

/** What a call building an outbound HTTP request configures. Varargs are spread, so URI variables follow the URI. */
public sealed interface ClientEffect extends Effect {
    /** One of RestTemplate's one-call exchanges ({@code getForObject}, {@code exchange}, ...): the URL first. */
    record Exchange(String method, List<Val> args) implements ClientEffect {
        public Exchange {
            args = List.copyOf(args);
        }

        @Override
        public String render() {
            return Effect.format(kind(), method, args);
        }
    }

    /** A base URL: RestTemplateBuilder's {@code rootUri}, or a WebClient or RestClient builder's {@code baseUrl}. */
    record BaseUrl(Optional<Val> url) implements ClientEffect {
        @Override
        public String render() {
            return Effect.format(kind(), url);
        }
    }

    /** A builder's {@code build()}: the client it configured. */
    record Build() implements ClientEffect {
        @Override
        public String render() {
            return kind();
        }
    }

    /** {@code WebClient.create(..)} or {@code RestClient.create(..)}: a client, with a base URL when one is passed. */
    record Create(List<Val> args) implements ClientEffect {
        public Create {
            args = List.copyOf(args);
        }

        @Override
        public String render() {
            return Effect.format(kind(), args);
        }
    }

    /** The HTTP method a fluent request starts with: {@code get()}, {@code post()}, ..., or {@code method(HttpMethod)}. */
    record Request(String method, List<Val> args) implements ClientEffect {
        public Request {
            args = List.copyOf(args);
        }

        @Override
        public String render() {
            return Effect.format(kind(), method, args);
        }
    }

    /** {@code uri(..)}: a template and its variables, a {@code URI}, or a function building one. */
    record Uri(List<Val> args) implements ClientEffect {
        public Uri {
            args = List.copyOf(args);
        }

        @Override
        public String render() {
            return Effect.format(kind(), args);
        }
    }

    /** How the response is read: {@code bodyToMono(T.class)}, {@code body(T.class)}, {@code toEntity(..)}, ... */
    record Body(String method, List<Val> args) implements ClientEffect {
        public Body {
            args = List.copyOf(args);
        }

        @Override
        public String render() {
            return Effect.format(kind(), method, args);
        }
    }
}
