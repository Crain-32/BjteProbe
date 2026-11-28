package dev.crain.bjteprobe.query;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Schema;
import org.junit.jupiter.api.Test;

/** {@link Queries#warmUp()} loads the installed schema and changes nothing a statement gives. */
class WarmUpTest {
    @Test
    void warmingUpLoadsTheSchemaAndChangesNoResult() {
        String text = "from item i select i.name";
        String before = Queries.run("t", text, TestSchema.scan()).results().getLast().render();
        Queries.warmUp();
        Queries.warmUp();
        assertThat(Schema.installed().relation("item")).isPresent();
        Result after = Queries.run("t", text, TestSchema.scan()).results().getLast();
        assertThat(after.render()).isEqualTo(before);
    }
}
