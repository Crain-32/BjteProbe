package fixture.deep;

import org.springframework.stereotype.Service;

/**
 * A recursion cycle of 8 methods reading an account's secret inside it, which the summaries don't settle in their
 * rounds: entered at l5, whose only way to the read is through the cycle.
 */
@Service
public class Loop {
    private final AccountRepository accounts;

    public Loop(AccountRepository accounts) {
        this.accounts = accounts;
    }

    public String l0(Long id, int n) {
        if (n == 0) {
            return accounts.findById(id).getSecret();
        }
        return l1(id, n - 1);
    }

    public String l1(Long id, int n) {
        return l2(id, n);
    }

    public String l2(Long id, int n) {
        return l3(id, n);
    }

    public String l3(Long id, int n) {
        return l4(id, n);
    }

    public String l4(Long id, int n) {
        return l5(id, n);
    }

    public String l5(Long id, int n) {
        return l6(id, n);
    }

    public String l6(Long id, int n) {
        return l7(id, n);
    }

    public String l7(Long id, int n) {
        return l0(id, n);
    }
}
