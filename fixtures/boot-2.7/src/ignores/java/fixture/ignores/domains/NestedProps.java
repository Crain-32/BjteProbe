package fixture.ignores.domains;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** The Boot binder makes its nested property and calls that's setter: np.inner.x=1 (case propsNested). */
@ConfigurationProperties("np")
public class NestedProps {
    private NestedPropsInner inner;

    public NestedPropsInner getInner() {
        return inner;
    }

    public void setInner(NestedPropsInner inner) {
        this.inner = inner;
    }
}
