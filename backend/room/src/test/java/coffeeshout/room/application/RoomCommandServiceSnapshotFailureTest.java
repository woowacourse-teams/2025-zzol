package coffeeshout.room.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.application.service.RoomCommandService;
import coffeeshout.room.application.service.RoomPresencePublisher;
import coffeeshout.room.application.service.RoomQueryService;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.player.PlayerName;
import coffeeshout.room.domain.repository.RoomRepository;
import coffeeshout.room.domain.repository.RoomStateSnapshotStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RoomCommandServiceSnapshotFailureTest {

    private static final JoinCode JOIN_CODE = new JoinCode("ABCD");
    private static final PlayerName HOST = new PlayerName("호스트");
    private static final PlayerName GUEST = new PlayerName("게스트");

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private RoomQueryService roomQueryService;

    @Mock
    private StreamPublisher streamPublisher;

    @Mock
    private RoomPresencePublisher roomPresencePublisher;

    @Mock
    private RoomStateSnapshotStore roomStateSnapshotStore;

    @InjectMocks
    private RoomCommandService roomCommandService;

    @Test
    void 스냅샷_저장에_실패해도_방_변경은_반영된다() {
        // given
        final Room room = new Room(JOIN_CODE, HOST, 0.7);
        given(roomQueryService.getByJoinCode(JOIN_CODE)).willReturn(room);
        given(roomRepository.save(room)).willReturn(room);
        willThrow(new IllegalStateException("스냅샷 저장 실패"))
                .given(roomStateSnapshotStore)
                .save(any());

        // when
        final Room joined = roomCommandService.joinGuest(JOIN_CODE, GUEST);

        // then
        assertThat(joined.getPlayers()).extracting(player -> player.getName()).containsExactly(HOST, GUEST);
    }

    @Test
    void 스냅샷_삭제에_실패해도_방은_삭제된다() {
        // given
        willThrow(new IllegalStateException("스냅샷 삭제 실패"))
                .given(roomStateSnapshotStore)
                .delete(JOIN_CODE);

        // when & then
        assertThatCode(() -> roomCommandService.delete(JOIN_CODE)).doesNotThrowAnyException();
        then(roomRepository).should().deleteByJoinCode(JOIN_CODE);
    }
}
