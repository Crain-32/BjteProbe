package fixture.ignores.live;

public class ReflectedWorker implements Runnable {
    @Override
    public void run() {
        Makes.reflected();
    }
}
