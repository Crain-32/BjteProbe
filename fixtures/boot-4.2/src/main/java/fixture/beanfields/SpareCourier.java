package fixture.beanfields;

public class SpareCourier implements Courier {
    @Override
    public void deliver(String message) {
        System.out.println("spare " + message);
    }
}
