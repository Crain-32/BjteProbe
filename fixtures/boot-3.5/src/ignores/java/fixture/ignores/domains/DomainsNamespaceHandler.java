package fixture.ignores.domains;

import org.springframework.beans.factory.xml.NamespaceHandlerSupport;

/** An XML namespace handler named only in META-INF/spring.handlers (case springHandlers). */
public class DomainsNamespaceHandler extends NamespaceHandlerSupport {
    @Override
    public void init() {
        Makes.springHandlers();
    }
}
