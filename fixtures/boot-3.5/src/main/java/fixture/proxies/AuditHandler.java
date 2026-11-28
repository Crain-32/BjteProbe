package fixture.proxies;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;

/** What every call on the AuditPort bean runs. Not a bean: ProxyConfig makes it. */
public class AuditHandler implements InvocationHandler {
    @Override
    public Object invoke(Object proxy, Method method, Object[] args) {
        System.out.println(method.getName());
        return null;
    }
}
