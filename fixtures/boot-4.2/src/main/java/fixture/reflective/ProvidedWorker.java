package fixture.reflective;

import org.springframework.stereotype.Component;

/** A bean, whose Tool is the Hammer bean; Workshop also makes one with ObjectProvider.getObject(Object...), which the NEW index doesn't see. */
@Component
public class ProvidedWorker {
    private final Tool tool;

    public ProvidedWorker(Tool tool) {
        this.tool = tool;
    }

    public void work(String job) {
        tool.use(job);
    }
}
