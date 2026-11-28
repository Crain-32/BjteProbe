package fixture.methodsecurity;

import org.springframework.stereotype.Service;

@Service
public class TenantService {
    @IsTenantAdmin
    public String purge(String tenant) {
        return "purged " + tenant;
    }
}
