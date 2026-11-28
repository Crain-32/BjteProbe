package fixture.ignores.domains;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import java.io.IOException;
import org.springframework.boot.jackson.JsonComponent;

/** Boot's Jackson module makes its nested serializer (case jsonComponent). */
@JsonComponent
public class Codec {
    public static class Ser extends JsonSerializer<CodecBody> {
        @Override
        public void serialize(CodecBody value, JsonGenerator generator, SerializerProvider provider) throws IOException {
            Makes.jsonComponent();
            generator.writeString("x");
        }
    }
}
