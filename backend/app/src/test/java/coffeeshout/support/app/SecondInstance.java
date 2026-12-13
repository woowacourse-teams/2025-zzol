package coffeeshout.support.app;

import coffeeshout.CoffeeShoutApplication;
import coffeeshout.support.CommonTestSchedulerConfig;
import coffeeshout.support.app.config.IntegrationTestConfig;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 테스트 컨텍스트와 같은 MySQL·Valkey를 보는 두 번째 애플리케이션 인스턴스.
 * 배포 중 blue와 green이 함께 떠 있는 구간을 테스트에서 만든다.
 */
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

    // application-test.yml의 값을 덮어써야 하므로 우선순위가 가장 높은 실행 인자로 넘긴다.
    private static String[] toArguments(Map<String, Object> containerProperties) {
        final Map<String, Object> properties = new HashMap<>(containerProperties);
        properties.put("server.port", 0);
        // 테스트 프로필의 ddl-auto: create는 기동할 때 테이블을 지우고 다시 만든다.
        // 첫 번째 인스턴스가 쓰는 스키마를 그대로 써야 한다.
        properties.put("spring.jpa.hibernate.ddl-auto", "none");
        return properties.entrySet().stream()
                .map(entry -> "--" + entry.getKey() + "=" + entry.getValue())
                .toArray(String[]::new);
    }

    public <T> T getBean(Class<T> type) {
        return context.getBean(type);
    }

    @Override
    public void close() {
        context.close();
    }
}
