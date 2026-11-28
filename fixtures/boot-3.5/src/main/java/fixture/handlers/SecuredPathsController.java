package fixture.handlers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Mappings the security fixtures' rules reach: FilterChainSecurityConfig's /public/** permitAll and POST /admin/**
 * hasRole(ADMIN) cover them for sure, a trailing slash included; IgnoringConfig's GET /status (an exact pattern) covers
 * /status only where the mapping matches no trailing slash (Framework 6.0 on). The params condition keeps it apart from
 * ConventionController's /status in Framework 7, which ignores @ApiRoute's convention-based path.
 */
@RestController
public class SecuredPathsController {
    @GetMapping("/public/info")
    public String info() {
        return "info";
    }

    @PostMapping("/admin/reset")
    public String reset() {
        return "reset";
    }

    @GetMapping(path = "/status", params = "verbose")
    public String status() {
        return "ok";
    }
}
