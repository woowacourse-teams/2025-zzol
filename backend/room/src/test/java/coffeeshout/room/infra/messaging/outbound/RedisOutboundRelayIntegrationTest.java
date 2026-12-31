package coffeeshout.room.infra.messaging.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import coffeeshout.RoomModuleIntegrationTest;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.RoomOwnerKey;
import coffeeshout.websocket.outbound.OutboundMessage;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

class RedisOutboundRelayIntegrationTest extends RoomModuleIntegrationTest {

    private static final String JOIN_CODE = "LMNS";
    private static final String OTHER_JOIN_CODE = "KPQR";

    private final List<String> received = new CopyOnWriteArrayList<>();
    private final RedisMessageListenerContainer container = new RedisMessageListenerContainer();

    @Autowired
    private RedisOutboundRelay relay;

    @Autowired
    private RoomOwnership roomOwnership;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private RedisConnectionFactory connectionFactory;

    @BeforeEach
    void 일시_채널을_구독한다() {
        final MessageListener listener =
                (message, pattern) -> received.add(new String(message.getBody(), StandardCharsets.UTF_8));
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(listener, ChannelTopic.of(TransientOutboundSubscriber.CHANNEL));
        container.afterPropertiesSet();
        container.start();
    }

    @AfterEach
    void 구독을_끝낸다() throws Exception {
        roomOwnership.release(JOIN_CODE);
        roomOwnership.release(OTHER_JOIN_CODE);
        container.destroy();
    }

    @Test
    void 방을_잃은_인스턴스의_일시_메시지는_나가지_않는다() {
        // given
        roomOwnership.claim(JOIN_CODE);
        roomOwnership.claim(OTHER_JOIN_CODE);
        relay.relayTransient(JOIN_CODE, 델타("잃기 전 델타"));
        await().atMost(Duration.ofSeconds(3)).until(() -> received.size() == 1);

        // when
        stringRedisTemplate.opsForHash().put(RoomOwnerKey.VALUE, JOIN_CODE, "http://10.0.0.2:8080#99");
        relay.relayTransient(JOIN_CODE, 델타("잃은 뒤 델타"));
        // 같은 연결로 뒤이어 보낸 메시지가 왔으면 앞의 메시지는 이미 버려졌다
        relay.relayTransient(OTHER_JOIN_CODE, 델타("다른 방 델타"));

        // then
        await().atMost(Duration.ofSeconds(3)).until(() -> received.stream().anyMatch(body -> body.contains("다른 방 델타")));
        assertThat(received).noneMatch(body -> body.contains("잃은 뒤 델타"));
    }

    @Test
    void 가지지_않은_방의_일시_메시지는_나가지_않는다() {
        // given
        roomOwnership.claim(OTHER_JOIN_CODE);

        // when
        relay.relayTransient(JOIN_CODE, 델타("가지지 않은 방 델타"));
        relay.relayTransient(OTHER_JOIN_CODE, 델타("다른 방 델타"));

        // then
        await().atMost(Duration.ofSeconds(3)).until(() -> !received.isEmpty());
        assertThat(received).singleElement().asString().contains("다른 방 델타");
    }

    private OutboundMessage 델타(String body) {
        return new OutboundMessage(
                "/topic/room/LMNS/worm", null, body.getBytes(StandardCharsets.UTF_8), "application/json");
    }
}
