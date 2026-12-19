package coffeeshout.room.infra.handover;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import coffeeshout.fixture.RoomFixture;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.repository.MemoryRoomRepository;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class RoomHandoverLifecycleTest {

    private static final JoinCode JOIN_CODE = new JoinCode("A4BX");

    private RoomOwnership roomOwnership;
    private MemoryRoomRepository roomRepository;
    private StreamPublisher streamPublisher;
    private RoomConnectionCloser roomConnectionCloser;
    private RoomHandoverLifecycle lifecycle;
    private Room room;

    @BeforeEach
    void setUp() {
        roomOwnership = mock(RoomOwnership.class);
        roomRepository = new MemoryRoomRepository();
        streamPublisher = mock(StreamPublisher.class);
        roomConnectionCloser = mock(RoomConnectionCloser.class);
        lifecycle = new RoomHandoverLifecycle(
                roomOwnership, roomRepository, streamPublisher, roomConnectionCloser, Duration.ofSeconds(1));
        room = roomRepository.save(RoomFixture.호스트_꾹이(JOIN_CODE));
        소유한다();
    }

    private void 소유한다() {
        given(roomOwnership.ownedJoinCodes()).willReturn(Set.of(JOIN_CODE.getValue()));
        given(roomOwnership.owns(JOIN_CODE.getValue())).willReturn(true);
    }

    private void 소유를_반납했다() {
        given(roomOwnership.ownedJoinCodes()).willReturn(Set.of());
        given(roomOwnership.owns(JOIN_CODE.getValue())).willReturn(false);
    }

    @Nested
    class 이관을_요청할_때 {

        @Test
        void 게임_중이_아닌_방은_이관_이벤트를_발행한다() {
            // when
            lifecycle.drainOnce();

            // then
            final ArgumentCaptor<RoomLifecycleEvent.HandedOver> captor =
                    ArgumentCaptor.forClass(RoomLifecycleEvent.HandedOver.class);
            verify(streamPublisher).publish(eq(RoomStreamKey.BROADCAST), captor.capture());
            assertThat(captor.getValue().joinCode()).isEqualTo(JOIN_CODE.getValue());
        }

        @Test
        void 게임_중인_방은_게임이_끝난_뒤에_이관한다() {
            // given
            room.markPlaying();
            lifecycle.drainOnce();
            verify(streamPublisher, never())
                    .publish(eq(RoomStreamKey.BROADCAST), any(RoomLifecycleEvent.HandedOver.class));

            // when
            room.showRoulette();
            lifecycle.drainOnce();

            // then
            verify(streamPublisher).publish(eq(RoomStreamKey.BROADCAST), any(RoomLifecycleEvent.HandedOver.class));
        }

        @Test
        void 한_방의_이관은_한_번만_요청한다() {
            // when
            lifecycle.drainOnce();
            lifecycle.drainOnce();

            // then
            verify(streamPublisher, times(1))
                    .publish(eq(RoomStreamKey.BROADCAST), any(RoomLifecycleEvent.HandedOver.class));
        }

        @Test
        void 발행에_실패하면_다음_주기에_다시_요청한다() {
            // given
            willThrow(new IllegalStateException("발행 실패"))
                    .willDoNothing()
                    .given(streamPublisher)
                    .publish(eq(RoomStreamKey.BROADCAST), any(RoomLifecycleEvent.HandedOver.class));

            // when
            lifecycle.drainOnce();
            lifecycle.drainOnce();

            // then
            verify(streamPublisher, times(2))
                    .publish(eq(RoomStreamKey.BROADCAST), any(RoomLifecycleEvent.HandedOver.class));
        }
    }

    @Nested
    class 연결을_끊을_때 {

        @Test
        void 소유를_반납하기_전에는_연결을_끊지_않는다() {
            // when
            lifecycle.drainOnce();

            // then
            verify(roomConnectionCloser, never()).closeAll(anyString());
        }

        @Test
        void 소유를_반납한_방의_연결을_한_번_끊는다() {
            // given
            lifecycle.drainOnce();
            소유를_반납했다();

            // when
            final boolean drained = lifecycle.drainOnce();
            lifecycle.drainOnce();

            // then
            verify(roomConnectionCloser, times(1)).closeAll(JOIN_CODE.getValue());
            assertThat(drained).isTrue();
        }
    }

    @Test
    void 컨텍스트를_일시정지할_때는_방을_넘기지_않는다() {
        // when & then
        assertThat(lifecycle.isPauseable()).isFalse();
    }

    @Test
    void 종료하면_새로_소유를_잡지_않게_한다() {
        // given
        소유를_반납했다();

        // when
        lifecycle.stop();

        // then
        verify(roomOwnership).startHandover();
    }

    @Test
    void 종료하면_소유한_방을_넘길_때까지_기다린다() {
        // given
        given(roomOwnership.ownedJoinCodes())
                .willReturn(Set.of(JOIN_CODE.getValue()))
                .willReturn(Set.of(JOIN_CODE.getValue()))
                .willReturn(Set.of());

        // when
        lifecycle.stop();

        // then
        verify(streamPublisher).publish(eq(RoomStreamKey.BROADCAST), any(RoomLifecycleEvent.HandedOver.class));
    }
}
