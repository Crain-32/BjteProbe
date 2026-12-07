package fixture.injection;

import org.springframework.beans.factory.annotation.Autowired;

/** No component: ReportConfig's @Bean method makes it, and Spring injects its @Autowired field as a component's. */
public class TallyReport {
    @Autowired
    private Tally tally;

    @Autowired(required = false)
    private Absent absent;
}
