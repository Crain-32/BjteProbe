package fixture.ignores.live;

public class InstantiatedWorker implements Runnable {
    @Override
    public void run() {
        Makes.instantiated();
    }
}
