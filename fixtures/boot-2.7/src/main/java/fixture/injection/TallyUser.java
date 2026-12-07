package fixture.injection;

import org.springframework.stereotype.Component;

/** Inherits the @Autowired setter as it is: Spring calls it. */
@Component
public class TallyUser extends TallySetterBase {
}
