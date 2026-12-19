package coffeeshout.room.infra.messaging.consumer;

import static org.assertj.core.api.Assertions.assertThat;

import coffeeshout.fixture.RoomFixture;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.exception.custom.BusinessException;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.RoomErrorCode;
import coffeeshout.room.domain.RoomStateSnapshot;
import coffeeshout.room.domain.event.RoomJoinResultEvent;
import coffeeshout.room.infra.messaging.RoomEventWaitManager;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RoomJoinResultConsumerTest {

    private static final String REQUEST_EVENT_ID = "join-1";

    private RoomEventWaitManager waitManager;
    private RoomJoinResultConsumer consumer;

    @BeforeEach
    void setUp() {
        waitManager = new RoomEventWaitManager();
        consumer = new RoomJoinResultConsumer(waitManager);
    }

    @Test
    void 성공_결과를_받으면_기다리던_요청에_방을_돌려준다() {
        // given
        final CompletableFuture<Room> future = waitManager.registerWait(REQUEST_EVENT_ID);
        final RoomStateSnapshot snapshot =
                RoomFixture.호스트_꾹이(new JoinCode("A4BX")).toSnapshot();

        // when
        consumer.accept(RoomJoinResultEvent.success(REQUEST_EVENT_ID, snapshot));

        // then
        assertThat(future.join().toSnapshot()).isEqualTo(snapshot);
    }

    @Test
    void 실패_결과를_받으면_같은_오류_코드로_요청을_실패시킨다() {
        // given
        final CompletableFuture<Room> future = waitManager.registerWait(REQUEST_EVENT_ID);

        // when
        consumer.accept(RoomJoinResultEvent.failure(
                REQUEST_EVENT_ID, new BusinessException(RoomErrorCode.ROOM_FULL, "방이 가득 찼습니다.")));

        // then
        final Throwable cause = future.handle((room, e) -> e instanceof CompletionException ? e.getCause() : e)
                .join();
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(cause).isInstanceOf(BusinessException.class);
            softly.assertThat(((BusinessException) cause).getErrorCode().getCode())
                    .isEqualTo("ROOM_FULL");
            softly.assertThat(((BusinessException) cause).getErrorCode().getStatusCode())
                    .isEqualTo(409);
        });
    }

    @Test
    void 기다리는_요청이_없으면_아무것도_하지_않는다() {
        // when & then
        consumer.accept(RoomJoinResultEvent.success(
                REQUEST_EVENT_ID, RoomFixture.호스트_꾹이().toSnapshot()));
        assertThat(waitManager.isWaiting(REQUEST_EVENT_ID)).isFalse();
    }
}
