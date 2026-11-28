package fixture.ignores.domains;

import org.springframework.boot.jackson.JacksonComponent;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

/** Boot's Jackson module makes its nested serializer (case jsonComponent). */
@JacksonComponent
public class Codec {
    public static class Ser extends ValueSerializer<CodecBody> {
        @Override
        public void serialize(CodecBody value, JsonGenerator generator, SerializationContext context) {
            Makes.jsonComponent();
            generator.writeString("x");
        }
    }
}
