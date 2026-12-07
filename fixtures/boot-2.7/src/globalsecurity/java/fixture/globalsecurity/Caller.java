package fixture.globalsecurity;

import org.springframework.stereotype.Component;

/** Calls each service through its proxy: advice(c) is what @EnableGlobalMethodSecurity's interceptor checks. */
@Component
public class Caller {
    private final AdminOperations admin;
    private final SecuredOperations secured;
    private final MarkedOperations marked;
    private final PreClassService preClass;
    private final SecuredRolesService securedRoles;
    private final BothService both;

    public Caller(PreClassService preClass, SecuredRolesService securedRoles, BothService both, AdminOperations admin, SecuredOperations secured, MarkedOperations marked) {
        this.admin = admin;
        this.secured = secured;
        this.marked = marked;
        this.preClass = preClass;
        this.securedRoles = securedRoles;
        this.both = both;
    }

    public String classPreMethodSecured() {
        return preClass.report();
    }

    public String securedAndRolesAllowed() {
        return securedRoles.purge();
    }

    public String bothOnMethod() {
        return both.archive();
    }

    public String inheritedUnderPreAuthorize() {
        return admin.status();
    }

    public String ownUnderPreAuthorize() {
        return admin.restart();
    }

    public String inheritedUnderSecured() {
        return secured.status();
    }

    public String ownUnderSecured() {
        return secured.rotate();
    }

    public String inheritedUnderMarkedClass() {
        return marked.status();
    }
}
