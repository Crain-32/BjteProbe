package fixture.methodsecurity.templates;

import org.springframework.stereotype.Service;

@Service
public class ReportingService {
    @HasRole(role = "ANALYST")
    public String quarterly() {
        return "q";
    }
}
