package fixture.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

public record Greeting(@JsonProperty("text") @NotBlank String message) {
}
