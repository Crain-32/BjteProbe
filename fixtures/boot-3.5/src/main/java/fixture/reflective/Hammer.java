package fixture.reflective;

import org.springframework.stereotype.Component;

@Component
public class Hammer implements Tool {
    @Override
    public void use(String job) {
        System.out.println("hammer " + job);
    }
}
