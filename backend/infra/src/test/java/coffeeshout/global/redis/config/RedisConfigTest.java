package coffeeshout.global.redis.config;

import static org.assertj.core.api.Assertions.assertThat;

import coffeeshout.global.redis.config.RedisProperties.Ssl;
import io.lettuce.core.ClientOptions;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettucePoolingClientConfiguration;

class RedisConfigTest {

    private final LettuceClientConfiguration clientConfiguration = new RedisConfig(
                    new RedisProperties("localhost", 6379, new Ssl(false)))
            .redisConnectionFactory()
            .getClientConfiguration();
    private final ClientOptions clientOptions =
            clientConfiguration.getClientOptions().orElseThrow();

    @Test
    void 커넥션마다_응답을_기다리는_명령_수에_상한을_둔다() {
        // 비동기 발행은 스레드가 발행 수를 눌러 주지 않아, Redis가 느려지면 이 상한이 명령이 쌓이는 것을 막는다
        assertThat(clientOptions.getRequestQueueSize()).isEqualTo(RedisConfig.REQUEST_QUEUE_SIZE);
    }

    @Test
    void 클라이언트_옵션을_직접_넣어도_명령_타임아웃은_켜져_있다() {
        // 직접 넣은 옵션이 Spring Data Redis 기본 옵션을 대신한다. 응답이 오지 않는 명령이 영원히 남지 않도록
        // 타임아웃이 켜져 있는지 본다
        assertThat(clientOptions.getTimeoutOptions().isTimeoutCommands()).isTrue();
    }

    @Test
    void 블로킹_연결이_모자라면_끝없이_기다리지_않고_예외로_알린다() {
        // 기본값은 무한 대기라, 연결을 얻지 못한 방의 구독이 로그 없이 멈춘다
        final LettucePoolingClientConfiguration pooling = (LettucePoolingClientConfiguration) clientConfiguration;
        assertThat(pooling.getPoolConfig().getMaxWaitDuration()).isEqualTo(RedisConfig.BLOCKING_CONNECTION_MAX_WAIT);
    }
}
