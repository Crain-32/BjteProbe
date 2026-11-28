package fixture.reflective;

import org.springframework.stereotype.Component;

/** A bean, whose Tool is the Hammer bean; Workshop also makes one with BeanUtils.instantiateClass(Constructor, Object...), which the NEW index doesn't see. */
@Component
public class UtilWorker {
    private final Tool tool;

    public UtilWorker(Tool tool) {
        this.tool = tool;
    }

    public void work(String job) {
        tool.use(job);
    }
}
