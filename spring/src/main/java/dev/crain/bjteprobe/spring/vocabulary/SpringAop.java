package dev.crain.bjteprobe.spring.vocabulary;

import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_BOOT;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_FRAMEWORK;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.always;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.bool;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.enums;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.integer;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.moved;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.strings;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.text;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.type;

import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.AttrSym;
import java.util.ArrayList;
import java.util.List;

/**
 * Proxies and the advice Spring runs through them: the annotations that switch each family on and mark the methods it
 * advises, their typed attributes, and the JDK types a JDK proxy is made from. Also {@code JdbcTemplate} and
 * {@code String}, which the request-data flow example names.
 *
 * <p>Each attribute's name and type is the same in spring-tx and spring-context 5.3.31, 6.2.19 and 7.1.0 (javap, the
 * fixtures' jars); the evidence for the defaults the advice functions read is in {@code spring/.../flow/Advice.java}.
 */
public final class SpringAop {
    /** {@code org.springframework.transaction.annotation.Transactional}, spring-tx. */
    public static final TypeSym TRANSACTIONAL = stable("transaction.annotation.Transactional");
    public static final TypeSym ENABLE_TRANSACTION_MANAGEMENT = stable("transaction.annotation.EnableTransactionManagement");
    /**
     * JTA's {@code @Transactional}, named {@code JtaTransactional} so that {@code @Transactional} stays Spring's:
     * {@code AnnotationTransactionAttributeSource} adds its parser when the class is present,
     * {@code javax.transaction.Transactional} in 5.3 and {@code jakarta.transaction.Transactional} from 6.0 (javap of
     * the static initialiser's {@code ClassUtils.isPresent} constant, 5.3.31, 6.0.0, 6.2.19, 7.1.0).
     */
    public static final TypeSym JTA_TRANSACTIONAL = moved("jakarta.transaction.JtaTransactional", SPRING_FRAMEWORK, "6.0",
            "javax.transaction.Transactional", "jakarta.transaction.Transactional");

    public static final TypeSym CACHEABLE = stable("cache.annotation.Cacheable");
    public static final TypeSym CACHE_PUT = stable("cache.annotation.CachePut");
    public static final TypeSym CACHE_EVICT = stable("cache.annotation.CacheEvict");
    public static final TypeSym CACHING = stable("cache.annotation.Caching");
    public static final TypeSym CACHE_CONFIG = stable("cache.annotation.CacheConfig");
    public static final TypeSym ENABLE_CACHING = stable("cache.annotation.EnableCaching");

    public static final TypeSym ASYNC = stable("scheduling.annotation.Async");
    public static final TypeSym ENABLE_ASYNC = stable("scheduling.annotation.EnableAsync");

    /** Switches on AspectJ-style auto-proxying ({@code @Aspect} beans); pointcuts aren't read. */
    public static final TypeSym ENABLE_ASPECTJ_AUTO_PROXY = stable("context.annotation.EnableAspectJAutoProxy");
    /** {@code org.aspectj.lang.annotation.Aspect}: a bean with it may advise any bean (not read). */
    public static final TypeSym ASPECT = type("aspectj.Aspect", always("org.aspectj.lang.annotation.Aspect", SPRING_FRAMEWORK));
    /** {@code @Validated} on a class: Boot's {@code MethodValidationPostProcessor} proxies it (not read). */
    public static final TypeSym VALIDATED = stable("validation.annotation.Validated");

    /**
     * Boot's {@code TransactionAutoConfiguration}, which enables transactions without {@code @EnableTransactionManagement}
     * when a {@code TransactionManager} bean exists: in spring-boot-autoconfigure to 3.x, in spring-boot-transaction's
     * {@code org.springframework.boot.transaction.autoconfigure} from 4.0 (jar listings of 2.7.18, 3.5.16, 4.1.2).
     */
    public static final TypeSym TRANSACTION_AUTO_CONFIGURATION = moved("TransactionAutoConfiguration", SPRING_BOOT, "4.0",
            "org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration",
            "org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration");

    /**
     * Interfaces a JDK proxy doesn't count ({@code ProxyProcessorSupport.isConfigurationCallbackInterface}, 5.3.31 to
     * 7.1.0): with only these, Spring proxies the class.
     */
    public static final TypeSym AWARE = stable("beans.factory.Aware");
    public static final TypeSym INITIALIZING_BEAN = stable("beans.factory.InitializingBean");
    public static final TypeSym DISPOSABLE_BEAN = stable("beans.factory.DisposableBean");
    public static final TypeSym CLOSEABLE = type("java.Closeable", always("java.io.Closeable", SPRING_FRAMEWORK));
    public static final TypeSym AUTO_CLOSEABLE = type("java.AutoCloseable", always("java.lang.AutoCloseable", SPRING_FRAMEWORK));

    /** {@code JdbcTemplate}, spring-jdbc: the request-data flow example's sink. */
    public static final TypeSym JDBC_TEMPLATE = stable("jdbc.core.JdbcTemplate");

    /**
     * JDK types: {@code java.lang.reflect.Proxy} and {@code InvocationHandler}, what a JDK proxy is made from, and
     * {@code String}, a flow's subject (a class that isn't the application's, followed as a value).
     */
    public static final TypeSym PROXY = type("java.Proxy", always("java.lang.reflect.Proxy", SPRING_FRAMEWORK));
    public static final TypeSym INVOCATION_HANDLER = type("java.InvocationHandler", always("java.lang.reflect.InvocationHandler", SPRING_FRAMEWORK));
    public static final TypeSym STRING = type("java.String", always("java.lang.String", SPRING_FRAMEWORK));

    /** {@code @Transactional}'s typed attributes. */
    public static final class Transactional {
        public static final AttrSym<List<String>> PROPAGATION = enums(TRANSACTIONAL, "propagation", always("propagation", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> ISOLATION = enums(TRANSACTIONAL, "isolation", always("isolation", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> READ_ONLY = bool(TRANSACTIONAL, "readOnly", always("readOnly", SPRING_FRAMEWORK));
        public static final AttrSym<Long> TIMEOUT = integer(TRANSACTIONAL, "timeout", always("timeout", SPRING_FRAMEWORK));
        public static final AttrSym<String> TRANSACTION_MANAGER = text(TRANSACTIONAL, "transactionManager", always("transactionManager", SPRING_FRAMEWORK));

        static List<AttrSym<?>> all() {
            return List.of(PROPAGATION, ISOLATION, READ_ONLY, TIMEOUT, TRANSACTION_MANAGER);
        }

        private Transactional() {
        }
    }

    /** JTA's {@code @Transactional}: {@code TxType value()}. */
    public static final class JtaTransactional {
        public static final AttrSym<List<String>> VALUE = enums(JTA_TRANSACTIONAL, "value", always("value", SPRING_FRAMEWORK));

        private JtaTransactional() {
        }
    }

    /** The cache annotations' names: {@code cacheNames}, an alias of {@code value} in each. */
    public static final class Caches {
        public static final AttrSym<List<String>> CACHEABLE = strings(SpringAop.CACHEABLE, "cacheNames", always("cacheNames", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> CACHE_PUT = strings(SpringAop.CACHE_PUT, "cacheNames", always("cacheNames", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> CACHE_EVICT = strings(SpringAop.CACHE_EVICT, "cacheNames", always("cacheNames", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> ALL_ENTRIES = bool(SpringAop.CACHE_EVICT, "allEntries", always("allEntries", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> CONFIG = strings(SpringAop.CACHE_CONFIG, "cacheNames", always("cacheNames", SPRING_FRAMEWORK));

        static List<AttrSym<?>> all() {
            return List.of(CACHEABLE, CACHE_PUT, CACHE_EVICT, ALL_ENTRIES, CONFIG);
        }

        private Caches() {
        }
    }

    /** {@code @Async}'s executor qualifier, {@code value}. */
    public static final class Async {
        public static final AttrSym<String> VALUE = text(ASYNC, "value", always("value", SPRING_FRAMEWORK));

        private Async() {
        }
    }

    /**
     * The switches the {@code @Enable...} annotations share: {@code proxyTargetClass}, {@code mode} and {@code order}
     * ({@code @EnableAspectJAutoProxy} has only {@code proxyTargetClass}, and {@code exposeProxy}).
     */
    public static final class Enable {
        public static final AttrSym<Tri> TX_PROXY_TARGET_CLASS = bool(ENABLE_TRANSACTION_MANAGEMENT, "proxyTargetClass", always("proxyTargetClass", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> TX_MODE = enums(ENABLE_TRANSACTION_MANAGEMENT, "mode", always("mode", SPRING_FRAMEWORK));
        public static final AttrSym<Long> TX_ORDER = integer(ENABLE_TRANSACTION_MANAGEMENT, "order", always("order", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> CACHING_PROXY_TARGET_CLASS = bool(ENABLE_CACHING, "proxyTargetClass", always("proxyTargetClass", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> CACHING_MODE = enums(ENABLE_CACHING, "mode", always("mode", SPRING_FRAMEWORK));
        public static final AttrSym<Long> CACHING_ORDER = integer(ENABLE_CACHING, "order", always("order", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> ASYNC_PROXY_TARGET_CLASS = bool(ENABLE_ASYNC, "proxyTargetClass", always("proxyTargetClass", SPRING_FRAMEWORK));
        public static final AttrSym<List<String>> ASYNC_MODE = enums(ENABLE_ASYNC, "mode", always("mode", SPRING_FRAMEWORK));
        public static final AttrSym<Long> ASYNC_ORDER = integer(ENABLE_ASYNC, "order", always("order", SPRING_FRAMEWORK));
        public static final AttrSym<Tri> ASPECTJ_PROXY_TARGET_CLASS = bool(ENABLE_ASPECTJ_AUTO_PROXY, "proxyTargetClass",
                always("proxyTargetClass", SPRING_FRAMEWORK));

        static List<AttrSym<?>> all() {
            return List.of(TX_PROXY_TARGET_CLASS, TX_MODE, TX_ORDER, CACHING_PROXY_TARGET_CLASS, CACHING_MODE, CACHING_ORDER, ASYNC_PROXY_TARGET_CLASS,
                    ASYNC_MODE, ASYNC_ORDER, ASPECTJ_PROXY_TARGET_CLASS);
        }

        private Enable() {
        }
    }

    private SpringAop() {
    }

    public static List<Symbol> symbols() {
        List<Symbol> symbols = new ArrayList<>(List.of(TRANSACTIONAL, ENABLE_TRANSACTION_MANAGEMENT, JTA_TRANSACTIONAL, CACHEABLE, CACHE_PUT, CACHE_EVICT,
                CACHING, CACHE_CONFIG, ENABLE_CACHING, ASYNC, ENABLE_ASYNC, ENABLE_ASPECTJ_AUTO_PROXY, ASPECT, VALIDATED,
                TRANSACTION_AUTO_CONFIGURATION, AWARE, INITIALIZING_BEAN, DISPOSABLE_BEAN, CLOSEABLE, AUTO_CLOSEABLE, JDBC_TEMPLATE, PROXY,
                INVOCATION_HANDLER, STRING));
        attributes().forEach(attribute -> symbols.add(attribute.spellings()));
        return List.copyOf(symbols);
    }

    /** The typed attributes of these annotations. */
    public static List<AttrSym<?>> attributes() {
        List<AttrSym<?>> attributes = new ArrayList<>(Transactional.all());
        attributes.add(JtaTransactional.VALUE);
        attributes.addAll(Caches.all());
        attributes.add(Async.VALUE);
        attributes.addAll(Enable.all());
        return List.copyOf(attributes);
    }

    private static TypeSym stable(String suffix) {
        return type(suffix, always("org.springframework." + suffix, SPRING_FRAMEWORK));
    }
}
