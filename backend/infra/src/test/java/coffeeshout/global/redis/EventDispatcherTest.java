package coffeeshout.global.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import coffeeshout.fixture.BaseEventDummy;
import coffeeshout.fixture.RoomScopedEventDummy;
import coffeeshout.global.metric.RedisStreamLatencyMetricService;
import coffeeshout.global.ownership.RoomAdopter;
import coffeeshout.global.ownership.RoomOwnership;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.annotation.Order;

@ExtendWith(MockitoExtension.class)
class EventDispatcherTest {

    private static final String STREAM_KEY = "room";

    @Mock
    RedisStreamLatencyMetricService latencyMetricService;

    @Mock
    RoomOwnership roomOwnership;

    @Mock
    ObjectProvider<RoomAdopter> roomAdopterProvider;

    @Mock
    RoomAdopter roomAdopter;

    GenericApplicationContext applicationContext;

    @AfterEach
    void tearDown() {
        if (applicationContext != null) {
            applicationContext.close();
        }
    }

    @SuppressWarnings("unchecked")
    private EventDispatcher dispatcherWith(Object... consumerBeans) {
        applicationContext = new GenericApplicationContext();
        for (int i = 0; i < consumerBeans.length; i++) {
            final Object bean = consumerBeans[i];
            applicationContext.registerBean("consumer" + i, (Class<Object>) bean.getClass(), () -> bean);
        }
        applicationContext.refresh();
        return new EventDispatcher(applicationContext, latencyMetricService, roomOwnership, roomAdopterProvider);
    }

    @Nested
    @DisplayName("이벤트 디스패치(handle)")
    class Handle {

        @Test
        @DisplayName("등록된 Consumer가 하나면 그 Consumer로 이벤트를 전달한다 (기존 동작 회귀)")
        void 등록된_Consumer가_하나면_그_Consumer로_이벤트를_전달한다() {
            // given
            final RecordingConsumer consumer = new RecordingConsumer();
            final EventDispatcher dispatcher = dispatcherWith(consumer);
            final BaseEventDummy event = BaseEventDummy.페이로드("단일");

            // when
            dispatcher.handle(STREAM_KEY, event);

            // then
            assertThat(consumer.received).containsExactly(event);
        }

        @Test
        @DisplayName("같은 이벤트 타입의 모든 Consumer에 팬아웃한다")
        void 같은_이벤트_타입의_모든_Consumer에_팬아웃한다() {
            // given
            final RecordingConsumer first = new RecordingConsumer();
            final RecordingConsumer second = new RecordingConsumer();
            final EventDispatcher dispatcher = dispatcherWith(first, second);
            final BaseEventDummy event = BaseEventDummy.페이로드("팬아웃");

            // when
            dispatcher.handle(STREAM_KEY, event);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(first.received).containsExactly(event);
                softly.assertThat(second.received).containsExactly(event);
            });
        }

        @Test
        @DisplayName("등록된 Consumer가 없으면 예외 없이 건너뛴다")
        void 등록된_Consumer가_없으면_예외_없이_건너뛴다() {
            // given
            final EventDispatcher dispatcher = dispatcherWith();
            final BaseEventDummy event = BaseEventDummy.페이로드("미등록");

            // when & then
            assertThatCode(() -> dispatcher.handle(STREAM_KEY, event)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("앞선 Consumer가 실패해도 다음 Consumer는 이벤트를 받는다")
        void 앞선_Consumer가_실패해도_다음_Consumer는_이벤트를_받는다() {
            // given
            final FailingConsumer failing = new FailingConsumer();
            final RecordingConsumer next = new RecordingConsumer();
            final EventDispatcher dispatcher = dispatcherWith(failing, next);
            final BaseEventDummy event = BaseEventDummy.페이로드("격리");

            // when
            dispatcher.handle(STREAM_KEY, event);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(failing.invoked).isTrue();
                softly.assertThat(next.received).containsExactly(event);
            });
        }

        @Test
        @DisplayName("다른 이벤트 타입의 Consumer는 호출되지 않는다")
        void 다른_이벤트_타입의_Consumer는_호출되지_않는다() {
            // given
            final RecordingConsumer consumer = new RecordingConsumer();
            final EventDispatcher dispatcher = dispatcherWith(consumer);
            final OtherEventDummy event = new OtherEventDummy(UUID.randomUUID().toString(), Instant.now());

            // when
            dispatcher.handle(STREAM_KEY, event);

            // then
            assertThat(consumer.received).isEmpty();
        }

        @Test
        @DisplayName("지연 메트릭 기록이 실패해도 Consumer는 이벤트를 받는다")
        void 지연_메트릭_기록이_실패해도_Consumer는_이벤트를_받는다() {
            // given
            willThrow(new RuntimeException("메트릭 실패"))
                    .given(latencyMetricService)
                    .recordLatency(anyString(), any(BaseEvent.class));
            final RecordingConsumer consumer = new RecordingConsumer();
            final EventDispatcher dispatcher = dispatcherWith(consumer);
            final BaseEventDummy event = BaseEventDummy.페이로드("메트릭");

            // when
            dispatcher.handle(STREAM_KEY, event);

            // then
            assertThat(consumer.received).containsExactly(event);
        }
    }

    @Nested
    class 방에_속한_이벤트를_받을_때 {

        private static final String JOIN_CODE = "ABCD";

        @Test
        void 소유한_방의_이벤트는_Consumer에_전달한다() {
            // given
            given(roomOwnership.owns(JOIN_CODE)).willReturn(true);
            final RoomEventRecordingConsumer consumer = new RoomEventRecordingConsumer();
            final EventDispatcher dispatcher = dispatcherWith(consumer);
            final RoomScopedEventDummy event = RoomScopedEventDummy.방_이벤트(JOIN_CODE);

            // when
            dispatcher.handle(STREAM_KEY, event);

            // then
            assertThat(consumer.received).containsExactly(event);
        }

        @Test
        void 다른_인스턴스가_소유한_방의_이벤트는_Consumer에_전달하지_않는다() {
            // given
            given(roomOwnership.owns(JOIN_CODE)).willReturn(false);
            given(roomOwnership.hasLiveOwner(JOIN_CODE)).willReturn(true);
            final RoomEventRecordingConsumer consumer = new RoomEventRecordingConsumer();
            final EventDispatcher dispatcher = dispatcherWith(consumer);

            // when
            dispatcher.handle(STREAM_KEY, RoomScopedEventDummy.방_이벤트(JOIN_CODE));

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(consumer.received).isEmpty();
                softly.check(() -> verify(roomAdopterProvider, never()).ifAvailable(any()));
            });
        }

        @Test
        void 소유_인스턴스가_없는_방의_이벤트를_받으면_방을_이어받고_처리한다() {
            // given
            given(roomOwnership.owns(JOIN_CODE)).willReturn(false, true);
            given(roomOwnership.hasLiveOwner(JOIN_CODE)).willReturn(false);
            willAnswer(invocation -> {
                        final Consumer<RoomAdopter> action = invocation.getArgument(0);
                        action.accept(roomAdopter);
                        return null;
                    })
                    .given(roomAdopterProvider)
                    .ifAvailable(any());
            final RoomEventRecordingConsumer consumer = new RoomEventRecordingConsumer();
            final EventDispatcher dispatcher = dispatcherWith(consumer);
            final RoomScopedEventDummy event = RoomScopedEventDummy.방_이벤트(JOIN_CODE);

            // when
            dispatcher.handle(STREAM_KEY, event);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.check(() -> verify(roomAdopter).adopt(JOIN_CODE));
                softly.assertThat(consumer.received).containsExactly(event);
            });
        }

        @Test
        void 다른_인스턴스가_방을_닫으면_소유자_캐시를_비우고_이어받지_않는다() {
            // given
            given(roomOwnership.owns(JOIN_CODE)).willReturn(false);
            final EventDispatcher dispatcher = dispatcherWith(new RoomEventRecordingConsumer());

            // when
            dispatcher.handle(STREAM_KEY, RoomScopedEventDummy.방을_닫는_이벤트(JOIN_CODE));

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.check(() -> verify(roomOwnership).forgetOwnedElsewhere(JOIN_CODE));
                softly.check(() -> verify(roomAdopterProvider, never()).ifAvailable(any()));
            });
        }

        @Test
        void 이어받지_못하면_Consumer에_전달하지_않는다() {
            // given
            given(roomOwnership.owns(JOIN_CODE)).willReturn(false);
            given(roomOwnership.hasLiveOwner(JOIN_CODE)).willReturn(false);
            final RoomEventRecordingConsumer consumer = new RoomEventRecordingConsumer();
            final EventDispatcher dispatcher = dispatcherWith(consumer);

            // when
            dispatcher.handle(STREAM_KEY, RoomScopedEventDummy.방_이벤트(JOIN_CODE));

            // then
            assertThat(consumer.received).isEmpty();
        }

        @Test
        void 방을_닫는_이벤트는_Consumer가_끝난_뒤에_소유를_반납한다() {
            // given
            given(roomOwnership.owns(JOIN_CODE)).willReturn(true);
            final AtomicBoolean released = new AtomicBoolean(false);
            willAnswer(invocation -> {
                        released.set(true);
                        return null;
                    })
                    .given(roomOwnership)
                    .release(JOIN_CODE);
            final List<Boolean> releasedWhenConsumed = new ArrayList<>();
            final RoomEventRecordingConsumer consumer =
                    new RoomEventRecordingConsumer(() -> releasedWhenConsumed.add(released.get()));
            final EventDispatcher dispatcher = dispatcherWith(consumer);

            // when
            dispatcher.handle(STREAM_KEY, RoomScopedEventDummy.방을_닫는_이벤트(JOIN_CODE));

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(releasedWhenConsumed).containsExactly(false);
                softly.assertThat(released).isTrue();
            });
        }

        @Test
        void 방을_닫는_이벤트의_Consumer가_실패해도_소유를_반납한다() {
            // given
            given(roomOwnership.owns(JOIN_CODE)).willReturn(true);
            final EventDispatcher dispatcher = dispatcherWith(new RoomEventRecordingConsumer(() -> {
                throw new IllegalStateException("정리 실패");
            }));

            // when
            dispatcher.handle(STREAM_KEY, RoomScopedEventDummy.방을_닫는_이벤트(JOIN_CODE));

            // then
            verify(roomOwnership).release(JOIN_CODE);
        }

        @Test
        void 방을_닫는_이벤트는_Consumer가_없어도_소유를_반납한다() {
            // given
            given(roomOwnership.owns(JOIN_CODE)).willReturn(true);
            final EventDispatcher dispatcher = dispatcherWith();

            // when
            dispatcher.handle(STREAM_KEY, RoomScopedEventDummy.방을_닫는_이벤트(JOIN_CODE));

            // then
            verify(roomOwnership).release(JOIN_CODE);
        }

        @Test
        void 방을_닫지_않는_이벤트는_소유를_반납하지_않는다() {
            // given
            given(roomOwnership.owns(JOIN_CODE)).willReturn(true);
            final EventDispatcher dispatcher = dispatcherWith(new RoomEventRecordingConsumer());

            // when
            dispatcher.handle(STREAM_KEY, RoomScopedEventDummy.방_이벤트(JOIN_CODE));

            // then
            verify(roomOwnership, never()).release(any());
        }

        @Test
        void 소유하지_않은_방을_닫는_이벤트는_소유를_반납하지_않는다() {
            // given
            given(roomOwnership.owns(JOIN_CODE)).willReturn(false);
            final EventDispatcher dispatcher = dispatcherWith(new RoomEventRecordingConsumer());

            // when
            dispatcher.handle(STREAM_KEY, RoomScopedEventDummy.방을_닫는_이벤트(JOIN_CODE));

            // then
            verify(roomOwnership, never()).release(any());
        }
    }

    static class RoomEventRecordingConsumer implements Consumer<RoomScopedEventDummy> {

        final List<RoomScopedEventDummy> received = new ArrayList<>();
        private final Runnable onAccept;

        RoomEventRecordingConsumer() {
            this(() -> {});
        }

        RoomEventRecordingConsumer(Runnable onAccept) {
            this.onAccept = onAccept;
        }

        @Override
        public void accept(RoomScopedEventDummy event) {
            onAccept.run();
            received.add(event);
        }
    }

    @Order(1)
    static class FailingConsumer implements Consumer<BaseEventDummy> {

        boolean invoked = false;

        @Override
        public void accept(BaseEventDummy event) {
            invoked = true;
            throw new RuntimeException("Consumer 처리 실패");
        }
    }

    @Order(2)
    static class RecordingConsumer implements Consumer<BaseEventDummy> {

        final List<BaseEventDummy> received = new ArrayList<>();

        @Override
        public void accept(BaseEventDummy event) {
            received.add(event);
        }
    }

    record OtherEventDummy(String eventId, Instant timestamp) implements BaseEvent {}
}
