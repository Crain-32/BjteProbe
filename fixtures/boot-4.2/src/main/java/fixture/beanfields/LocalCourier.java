package fixture.beanfields;

public class LocalCourier implements Courier {
    @Override
    public void deliver(String message) {
        System.out.println("local " + message);
    }
}
