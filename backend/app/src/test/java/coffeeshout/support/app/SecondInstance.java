package coffeeshout.support.app;

import coffeeshout.CoffeeShoutApplication;
import coffeeshout.support.CommonTestSchedulerConfig;
import coffeeshout.support.app.config.IntegrationTestConfig;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

public final class SecondInstance implements AutoCloseable {

    private final ConfigurableApplicationContext context;

    private SecondInstance(ConfigurableApplicationContext context) {
        this.context = context;
    }

    public static SecondInstance start(Map<String, Object> containerProperties) {
        final ConfigurableApplicationContext context = new SpringApplicationBuilder(
                        CoffeeShoutApplication.class, IntegrationTestConfig.class, CommonTestSchedulerConfig.class)
                .profiles("test")
                .run(toArguments(containerProperties));
        return new SecondInstance(context);
    }

    private static String[] toArguments(Map<String, Object> containerProperties) {
        final Map<String, Object> properties = new HashMap<>(containerProperties);
        properties.put("server.port", 0);
        properties.put("spring.jpa.hibernate.ddl-auto", "none");
        return properties.entrySet().stream()
                .map(entry -> "--" + entry.getKey() + "=" + entry.getValue())
                .toArray(String[]::new);
    }

    public <T> T getBean(Class<T> type) {
        return context.getBean(type);
    }

    public <T> T getBean(String name, Class<T> type) {
        return context.getBean(name, type);
    }

    @Override
    public void close() {
        context.close();
    }
}
