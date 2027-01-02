package coffeeshout.global.redis.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.ownership.RoomOwnershipLostEvent;
import coffeeshout.global.ownership.RoomOwnershipReleasedEvent;
import coffeeshout.global.redis.stream.StreamRecordHandler;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.stream.StreamListener;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;
import org.springframework.data.redis.stream.Subscription;

@ExtendWith(MockitoExtension.class)
class RoomEventSubscriberTest {

    private static final String JOIN_CODE = "ABCD";
    private static final String OWNER_ID = "http://10.0.0.1:8080#1";
    private static final String RECORD_ID = "5-0";

    @Mock
    private StreamMessageListenerContainer<String, MapRecord<String, String, String>> container;

    @Mock
    private StreamRecordHandler recordHandler;

    @Mock
    private RoomOwnership roomOwnership;

    @Mock
    private Subscription subscription;

    @Captor
    private ArgumentCaptor<StreamListener<String, MapRecord<String, String, String>>> listener;

    @InjectMocks
    private RoomEventSubscriber subscriber;

    @BeforeEach
    void setUp() {
        given(roomOwnership.ownerId(JOIN_CODE)).willReturn(Optional.of(OWNER_ID));
        given(container.register(any(), any())).willReturn(subscription);
        subscriber.subscribe(JOIN_CODE, RoomEventStream.FROM_START);
    }

    @Test
    void 이미_구독한_방은_다시_구독하지_않는다() {
        // when
        subscriber.subscribe(JOIN_CODE, RoomEventStream.FROM_START);

        // then
        then(container).should(times(1)).register(any(), any());
    }

    @Test
    void 소유를_잃으면_구독을_끊는다() {
        // when
        subscriber.unsubscribe(new RoomOwnershipLostEvent(JOIN_CODE));

        // then
        then(container).should().remove(subscription);
    }

    @Test
    void 소유를_반납하면_구독을_끊는다() {
        // when
        subscriber.unsubscribe(new RoomOwnershipReleasedEvent(JOIN_CODE));

        // then
        then(container).should().remove(subscription);
    }

    @Test
    void 구독하기_전에_소유를_잃은_방은_구독하지_않는다() {
        // given
        final String lost = "EFGH";

        // when
        subscriber.subscribe(lost, RoomEventStream.FROM_START);

        // then
        then(roomOwnership).should().ownerId(lost);
        then(container).should(times(1)).register(any(), any());
    }

    @Test
    void 처리하다_Error가_나도_폴링_스레드로_새지_않는다() {
        // given
        willThrow(new StackOverflowError()).given(recordHandler).handle(any(), any());

        // when & then
        assertThatCode(this::이벤트를_받는다).doesNotThrowAnyException();
    }

    @Test
    void 이벤트를_처리한_뒤에_읽으면_그_이벤트의_ID를_함께_준다() {
        // when
        이벤트를_받는다();

        // then
        final RoomEventProgress progress = subscriber.progresses().get(JOIN_CODE);
        assertThat(progress.ownerId()).isEqualTo(OWNER_ID);
        assertThat(progress.readIfIdle(Optional::of)).contains(RECORD_ID);
    }

    @Test
    void 구독을_끊은_뒤에_늦게_온_이벤트는_처리하지_않는다() {
        // given
        subscriber.unsubscribe(new RoomOwnershipLostEvent(JOIN_CODE));

        // when
        이벤트를_받는다();

        // then
        then(recordHandler).should(never()).handle(any(), any());
    }

    private void 이벤트를_받는다() {
        then(container).should().register(any(), listener.capture());
        listener.getValue()
                .onMessage(StreamRecords.newRecord()
                        .in(RoomEventStream.key(JOIN_CODE))
                        .withId(RECORD_ID)
                        .ofMap(Map.of("payload", "{}")));
    }
}
