package fixture.startup;

import org.springframework.stereotype.Component;

/** Calls FinalReport through the interface it is injected as. */
@Component
public class ReportReader {
    private final Report report;

    public ReportReader(Report report) {
        this.report = report;
    }

    public String read() {
        return report.export();
    }
}
