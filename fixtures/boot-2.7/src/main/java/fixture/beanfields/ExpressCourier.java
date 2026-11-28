package fixture.beanfields;

public class ExpressCourier implements Courier {
    @Override
    public void deliver(String message) {
        System.out.println("express " + message);
    }
}
