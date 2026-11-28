package fixture.reflective;

import org.springframework.stereotype.Component;

/** A bean, whose Tool is the Hammer bean; Workshop also makes one with Constructor.newInstance(..), which the NEW index doesn't see. */
@Component
public class ReflectWorker {
    private final Tool tool;

    public ReflectWorker(Tool tool) {
        this.tool = tool;
    }

    public void work(String job) {
        tool.use(job);
    }
}
