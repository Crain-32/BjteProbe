package fixture.ignores.live;

import org.springframework.context.annotation.ImportSelector;
import org.springframework.core.type.AnnotationMetadata;

public class LiveSelector implements ImportSelector {
    @Override
    public String[] selectImports(AnnotationMetadata metadata) {
        return new String[] {"fixture.ignores.live.SelectedThing", "fixture.ignores.live.SelectedCustomizer"};
    }
}
