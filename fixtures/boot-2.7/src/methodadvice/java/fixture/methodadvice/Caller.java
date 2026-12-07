package fixture.methodadvice;

import org.springframework.stereotype.Component;

/** Calls each service through its proxy: advice(c) is what @EnableMethodSecurity's interceptors check. */
@Component
public class Caller {
    private final AdminOperations admin;
    private final SecuredOperations secured;
    private final MarkedOperations marked;
    private final MetaService meta;
    private final ReportService report;
    private final LedgerService ledger;

    public Caller(MetaService meta, ReportService report, LedgerService ledger, AdminOperations admin, SecuredOperations secured, MarkedOperations marked) {
        this.admin = admin;
        this.secured = secured;
        this.marked = marked;
        this.meta = meta;
        this.report = report;
        this.ledger = ledger;
    }

    public String twoComposed() {
        return meta.meta();
    }

    public String interfaceAndSuperclass() {
        return report.export();
    }

    public String interfaceAndImplementation() {
        return ledger.post();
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
