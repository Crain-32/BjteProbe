package fixture.security.dispatch;

import org.springframework.security.config.annotation.ObjectPostProcessor;

/** An ObjectPostProcessor that changes nothing: a registry setting the security grammar doesn't know. */
public final class NoPostProcessing {
    public static final ObjectPostProcessor<Object> NONE = new ObjectPostProcessor<Object>() {
        @Override
        public <O> O postProcess(O object) {
            return object;
        }
    };

    private NoPostProcessing() {
    }
}
