package fixture.ignores.domains;

import org.springframework.beans.factory.SmartInitializingSingleton;

/** Spring calls the lambda's {@code afterSingletonsInstantiated}: this default method. */
public interface Hook extends SmartInitializingSingleton {
    void fire();

    @Override
    default void afterSingletonsInstantiated() {
        Makes.lambdaDefault();
    }
}
