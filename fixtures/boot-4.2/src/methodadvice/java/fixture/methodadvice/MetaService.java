package fixture.methodadvice;

import org.springframework.stereotype.Service;

/** Two composed annotations, each carrying a different @PreAuthorize: Security allows one, so every call fails. */
@Service
public class MetaService {
    @IsAdmin
    @IsOther
    public String meta() {
        return "meta";
    }
}
