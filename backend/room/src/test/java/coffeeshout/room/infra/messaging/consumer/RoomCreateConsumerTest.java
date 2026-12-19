package coffeeshout.room.infra.messaging.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.room.StreamMockedServiceTest;
import coffeeshout.room.application.service.RoomQueryService;
import coffeeshout.room.domain.service.JoinCodeGenerator;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RoomCreateConsumerTest extends StreamMockedServiceTest {

    @Autowired
    Consumer<RoomLifecycleEvent.Created> roomCreateEventConsumer;

    @Autowired
    RoomQueryService roomQueryService;

    @Autowired
    JoinCodeGenerator joinCodeGenerator;

    JoinCode joinCode;

    @BeforeEach
    void setUp() {
        joinCode = joinCodeGenerator.generate();
    }

    @Test
    void 방_생성_이벤트를_처리해도_방을_만들지_않는다() {
        // given
        RoomLifecycleEvent.Created event = new RoomLifecycleEvent.Created("호스트", joinCode.getValue());

        // when
        roomCreateEventConsumer.accept(event);

        // then
        assertThat(roomQueryService.existsByJoinCode(joinCode)).isFalse();
    }

    @Test
    void 방_생성_이벤트_처리_시_방_삭제_스케줄러가_호출된다() {
        // given
        String hostName = "호스트";

        RoomLifecycleEvent.Created event = new RoomLifecycleEvent.Created(hostName, joinCode.getValue());

        // when
        roomCreateEventConsumer.accept(event);

        // then
        verify(delayedRoomRemovalService).scheduleRemoveRoom(joinCode);
    }
}
