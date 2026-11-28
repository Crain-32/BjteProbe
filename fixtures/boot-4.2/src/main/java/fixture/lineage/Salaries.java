package fixture.lineage;

import java.math.BigDecimal;

/**
 * Payload from a parameter: a helper reads the accessors of an object its caller built.
 * The values must trace to the caller's Employee, not stop at SalaryRaised.
 */
public class Salaries {
    public SalaryMessage raise(Employee employee) {
        return publish(new SalaryRaised(employee.name(), employee.salary()));
    }

    SalaryMessage publish(SalaryRaised event) {
        return new SalaryMessage(event.name(), event.salary());
    }
}

record Employee(String name, BigDecimal salary) {
}

record SalaryRaised(String name, BigDecimal salary) {
}

record SalaryMessage(String name, BigDecimal salary) {
}
