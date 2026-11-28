package fixture.grammarreads;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The grammar-reads application: a role hierarchy and a router whose chains are handed to code the tracer doesn't
 * follow, so a statement that reads them only through {@code role(..)} or {@code handler} has an UNKNOWN whose reason
 * is those chains' {@code TRACE_HANDED}. An application of its own, so the main application's answers don't move. Read
 * by GrammarReadsTest only. Compiled, never run.
 */
@SpringBootApplication
public class GrammarReadsApplication {
    public static void main(String[] args) {
        SpringApplication.run(GrammarReadsApplication.class, args);
    }
}
