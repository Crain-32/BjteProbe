Here's the draft:

- [x] I checked docs/limitations.md and this answer isn't listed there as expected.

### The query

```text
bprobe --sources build/libs/orders-service.jar --query-file place.query

with domain spring {
    from method m, m.calls c where m == com.acme.orders.OrderService#place(..)
    select c.target, proxied(c), advice(c)
}
```

### The output

```text
from method m, m.calls c
where m == com.acme.orders.OrderService#place(..)
select c.target, proxied(c), advice(c)
-- 3 rows, complete, under scope App: c.target | proxied(c) | advice(c)
com.acme.orders.AuditPort#record(java.lang.String) | TRUE | []
    because bean auditPort is a JDK proxy: com.acme.orders.ProxyConfig#auditPort() returns Proxy.newProxyInstance, so every call runs its InvocationHandler's invoke @ c.a.o.ProxyConfig#auditPort
com.acme.orders.PaymentService#charge(com.acme.orders.Order) | TRUE | [@Transactional REQUIRED]
    because bean paymentService (PaymentService) is proxied (@Transactional REQUIRED on its methods), a CGLIB proxy @ c.a.o.OrderService#place:32
    because AopAutoConfiguration's ClassProxyingConfiguration (or CglibAutoProxyConfiguration with AspectJ) matches when spring.aop.proxy-target-class is true or missing, and forces the auto-proxy creator to proxy classes (Boot 2.7.18, 3.5.16, 4.2.0) @ o.s.b.a.a.AopAutoConfiguration$ClassProxyingConfiguration#new
    because @EnableTransactionManagement on ProxyConfig: BeanFactoryTransactionAttributeSourceAdvisor, ordered by @EnableTransactionManagement's order; AnnotationTransactionAttributeSource reads any method a proxy can call (6.0.0 on: constructed with publicMethodsOnly false) @ o.s.t.a.ProxyTransactionManagementConfiguration#transactionAdvisor
com.acme.orders.OrderService#validate(com.acme.orders.Order) | FALSE | []
    because a self-call: the receiver is this, the target object itself, not its proxy @ c.a.o.OrderService#place:33
```

### What you expected

`validate` is called as `self.validate(order)` through an `@Autowired @Lazy` self-reference, which is the Spring proxy, so proxied(c) should be TRUE and advice(c) `[@Transactional REQUIRES_NEW]`.

### Detected versions

```text
from component c
select c.name, c.version
-- 6 rows, complete: c.name | c.version
"jackson2" | "2.21.4"
"reactor-core" | "3.7.19"
"servlet-api" | "6.0"
"spring-boot" | "3.5.16"
"spring-framework" | "6.2.19"
"spring-security" | "6.5.11"

bprobe 0.1.0-SNAPSHOT
includes Lanterna 3.1.5 (LGPL-3.0), SnakeYAML 2.7 (Apache-2.0); see META-INF/licenses
```

### Smallest code that shows it

```java
package com.acme.orders;

@Service
public class OrderService {
    @Autowired @Lazy private OrderService self;
    @Autowired private PaymentService payments;

    public void place(Order order) {
        payments.charge(order);
        self.validate(order);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void validate(Order order) { }
}
```
