package coffeeshout.room.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;

import coffeeshout.RoomModuleServiceTest;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.application.service.RoomService;
import coffeeshout.room.domain.service.JoinCodeGenerator;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.room.infra.persistence.RoomEntity;
import coffeeshout.room.infra.persistence.RoomJpaRepository;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 방 생성이 중간에 실패하면 이 인스턴스의 메모리에 방이 남지 않는지 검증한다(#1940).
 * 메모리에 방만 남으면 삭제 예약이 걸리지 않아 그 방은 지워지지 않는다.
 */
class RoomServiceCreateFailureTest extends RoomModuleServiceTest {

    private static final JoinCode JOIN_CODE = new JoinCode("ABCD");

    @Autowired
    RoomService roomService;

    @Autowired
    RoomOwnership roomOwnership;

    @MockitoBean
    JoinCodeGenerator joinCodeGenerator;

    @MockitoSpyBean
    RoomJpaRepository roomJpaRepository;

    @MockitoSpyBean
    StreamPublisher streamPublisher;

    @BeforeEach
    void setUp() {
        given(joinCodeGenerator.generate()).willReturn(JOIN_CODE);
    }

    @Test
    void 방_기록_저장에_실패하면_메모리에_방을_만들지_않는다() {
        // given
        willThrow(new DataIntegrityViolationException("저장 실패"))
                .given(roomJpaRepository)
                .save(any(RoomEntity.class));

        // when & then
        assertThatThrownBy(() -> roomService.createRoom("호스트")).isInstanceOf(DataIntegrityViolationException.class);
        방이_남지_않았다();
    }

    @Test
    void 생성_이벤트_발행에_실패하면_메모리의_방과_소유를_되돌린다() {
        // given
        willThrow(new RedisConnectionFailureException("발행 실패"))
                .given(streamPublisher)
                .publish(eq(RoomStreamKey.BROADCAST), any(RoomLifecycleEvent.Created.class));

        // when & then
        assertThatThrownBy(() -> roomService.createRoom("호스트")).isInstanceOf(RedisConnectionFailureException.class);
        방이_남지_않았다();
    }

    private void 방이_남지_않았다() {
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(roomService.roomExists(JOIN_CODE.getValue())).isFalse();
            softly.assertThat(roomOwnership.owns(JOIN_CODE.getValue())).isFalse();
        });
    }
}
