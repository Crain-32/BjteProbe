package fixture.ignores.domains;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Jackson makes it through its {@code @JsonCreator} factory (case jsonCreator). */
public class CreatorBody {
    private CreatorBody() {
    }

    @JsonCreator
    public static CreatorBody of(@JsonProperty("name") String name) {
        Makes.jsonCreator();
        return new CreatorBody();
    }
}
