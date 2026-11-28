package fixture.beanfields;

/**
 * Three application implementations. Only ExpressCourier is a bean, made by an @Bean method declared as this interface
 * (CourierConfig); LocalCourier and SpareCourier are only ever made with new.
 */
public interface Courier {
    void deliver(String message);
}
