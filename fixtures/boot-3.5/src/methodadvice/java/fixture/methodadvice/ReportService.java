package fixture.methodadvice;

import org.springframework.stereotype.Service;

/** export() has no annotation of its own; the interface's and the superclass's differ, so every call fails. */
@Service
public class ReportService extends ReportBase implements ReportApi {
    @Override
    public String export() {
        return "report";
    }
}
