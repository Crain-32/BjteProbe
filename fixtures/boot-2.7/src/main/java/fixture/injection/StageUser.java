package fixture.injection;

import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Both Stage beans are Stages; whether declaredStage is a FastStage candidate depends on creation order. */
@Component
public class StageUser {
    @Autowired
    private List<Stage> stages;

    @Autowired
    private FastStage fast;
}
