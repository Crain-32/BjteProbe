package fixture.ignores.live;

import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Component;

/** A bean that makes Runnables by reflection, then runs them. */
@Component
public class ReflectingDesk {
    public void work() throws Exception {
        Runnable reflected = ReflectedWorker.class.getDeclaredConstructor().newInstance();
        new Thread(reflected).start();
        Runnable instantiated = BeanUtils.instantiateClass(InstantiatedWorker.class);
        new Thread(instantiated).start();
    }
}
