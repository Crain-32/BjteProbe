package fixture.injection;

import org.springframework.beans.factory.annotation.Autowired;

/** A field of a type variable: what Spring injects is what each subclass binds T to. */
public abstract class Holder<T> {
    @Autowired
    protected T held;
}
