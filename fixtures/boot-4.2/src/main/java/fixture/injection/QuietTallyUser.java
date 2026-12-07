package fixture.injection;

import org.springframework.stereotype.Component;

/**
 * Overrides the @Autowired setter without @Autowired: Spring never calls it, since the inherited method is no longer
 * the one this class runs (AutowiredAnnotationBeanPostProcessor keeps a method only where ClassUtils.getMostSpecificMethod
 * returns it) and the override has no annotation.
 */
@Component
public class QuietTallyUser extends TallySetterBase {
    @Override
    public void setTally(Tally tally) {
    }
}
