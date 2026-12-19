package coffeeshout.global.redis;

import coffeeshout.global.metric.RedisStreamLatencyMetricService;
import coffeeshout.global.ownership.RoomAdopter;
import coffeeshout.global.ownership.RoomOwnership;
import java.util.List;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ResolvableType;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class EventDispatcher {

    private final ApplicationContext applicationContext;
    private final RedisStreamLatencyMetricService latencyMetricService;
    private final RoomOwnership roomOwnership;
    private final ObjectProvider<RoomAdopter> roomAdopter;

    // 동일 이벤트 타입의 Consumer 전체에 팬아웃한다 (ADR-0025 결정 6 — 예: RoomLifecycleEvent.Created를
    // RoomCreateConsumer와 GameSessionInitConsumer가 함께 처리). 한 Consumer의 실패가
    // 나머지 Consumer의 이벤트 수신을 막지 않도록 개별 격리한다
    public void handle(String streamKey, BaseEvent event) {
        recordLatency(streamKey, event);

        if (event instanceof RoomScopedEvent roomEvent && !ownsOrAdopts(roomEvent)) {
            log.debug(
                    "소유하지 않은 방의 이벤트를 건너뜁니다: eventType={}, joinCode={}", EventTypeName.of(event), roomEvent.joinCode());
            return;
        }

        final List<Consumer<BaseEvent>> consumers = findConsumers(event.getClass());
        if (consumers.isEmpty()) {
            log.warn("등록된 Consumer 없음, 이벤트를 건너뜁니다: eventType={}", EventTypeName.of(event));
        }
        for (Consumer<BaseEvent> consumer : consumers) {
            try {
                consumer.accept(event);
            } catch (Exception e) {
                log.error(
                        "이벤트 처리 실패: consumer={}, message={}",
                        consumer.getClass().getSimpleName(),
                        event,
                        e);
            }
        }
        releaseIfRoomClosed(event);
    }

    private boolean ownsOrAdopts(RoomScopedEvent event) {
        final String joinCode = event.joinCode();
        if (roomOwnership.owns(joinCode)) {
            return true;
        }
        if (event.closesRoom()) {
            roomOwnership.forgetOwnedElsewhere(joinCode);
            return false;
        }
        if (roomOwnership.hasLiveOwner(joinCode)) {
            return false;
        }
        try {
            roomAdopter.ifAvailable(adopter -> adopter.adopt(joinCode));
        } catch (RuntimeException e) {
            log.warn("소유 인스턴스가 없는 방을 이어받지 못했습니다: joinCode={}", joinCode, e);
        }
        return roomOwnership.owns(joinCode);
    }

    private void releaseIfRoomClosed(BaseEvent event) {
        if (event instanceof RoomScopedEvent roomEvent && roomEvent.closesRoom()) {
            roomOwnership.release(roomEvent.joinCode());
        }
    }

    private void recordLatency(String streamKey, BaseEvent event) {
        try {
            latencyMetricService.recordLatency(streamKey, event);
        } catch (Exception e) {
            log.warn("Redis Stream 지연 메트릭 기록 실패: eventId={}", event.eventId(), e);
        }
    }

    private List<Consumer<BaseEvent>> findConsumers(Class<? extends BaseEvent> eventType) {
        final ResolvableType type = ResolvableType.forClassWithGenerics(Consumer.class, eventType);
        final ObjectProvider<Consumer<BaseEvent>> provider = applicationContext.getBeanProvider(type);
        return provider.orderedStream().toList();
    }
}
