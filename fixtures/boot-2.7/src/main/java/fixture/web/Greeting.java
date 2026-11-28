package fixture.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import javax.validation.constraints.NotBlank;

public class Greeting {
    @NotBlank
    private String message;

    public Greeting() {
    }

    public Greeting(String message) {
        this.message = message;
    }

    @JsonProperty("text")
    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
