package fixture.methodsecurity.families;

import org.springframework.stereotype.Service;

/** Implements AccountApi without annotations of its own: what applies comes from the interface. */
@Service
public class AccountService implements AccountApi {
    @Override
    public String account(String id) {
        return "account " + id;
    }

    @Override
    public String owner(String id) {
        return "owner of " + id;
    }
}
