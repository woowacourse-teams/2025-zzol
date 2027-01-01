package coffeeshout.room.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import coffeeshout.fixture.RoomFixture;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.domain.QrCode;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.RoomState;
import coffeeshout.room.domain.RoomStateSnapshot;
import coffeeshout.room.domain.player.Player;
import coffeeshout.room.domain.player.PlayerName;
import coffeeshout.room.domain.repository.MemoryRoomRepository;
import coffeeshout.room.domain.repository.RoomRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RoomStateSnapshotPartTest {

    private static final JoinCode JOIN_CODE = new JoinCode("A4BX");
    private static final String CODE = JOIN_CODE.getValue();

    @Mock
    private DelayedRoomRemovalService delayedRoomRemovalService;

    @Mock
    private QrCodeService qrCodeService;

    @Mock
    private RoomPresencePublisher roomPresencePublisher;

    @Mock
    private RoomOwnership roomOwnership;

    @Mock
    private StreamPublisher streamPublisher;

    private RoomRepository roomRepository;
    private RoomCommandService roomCommandService;
    private RoomStateSnapshotPart part;
    private Room room;

    @BeforeEach
    void setUp() {
        roomRepository = new MemoryRoomRepository();
        final RoomQueryService roomQueryService = new RoomQueryService(roomRepository);
        roomCommandService = new RoomCommandService(
                roomRepository, roomQueryService, streamPublisher, roomPresencePublisher, roomOwnership);
        part = new RoomStateSnapshotPart(
                roomRepository, roomQueryService, roomCommandService, delayedRoomRemovalService, qrCodeService);
        room = roomRepository.save(RoomFixture.호스트_꾹이(JOIN_CODE));
    }

    @Nested
    class 저장할_때 {

        @Test
        void 메모리에_없는_방은_저장하지_않는다() {
            assertThat(part.capture("ZZZZ")).isEmpty();
        }

        @Test
        void 게임_중인_방도_저장한다() {
            // given
            room.markPlaying();

            // when & then
            assertThat(part.capture(CODE)).map(RoomStateSnapshot::roomState).contains(RoomState.PLAYING);
        }

        @Test
        void 방을_바꾸는_일과_상태를_뜨는_일은_같은_락을_잡아_겹치지_않는다() {
            // given
            final Room observed = spy(room);
            final AtomicBoolean lockedOnMutate = new AtomicBoolean();
            final AtomicBoolean lockedOnCapture = new AtomicBoolean();
            willAnswer(invocation -> {
                        lockedOnMutate.set(Thread.holdsLock(observed));
                        return invocation.callRealMethod();
                    })
                    .given(observed)
                    .applyGameResult(순위(), 1);
            willAnswer(invocation -> {
                        lockedOnCapture.set(Thread.holdsLock(observed));
                        return invocation.callRealMethod();
                    })
                    .given(observed)
                    .toSnapshot();
            roomRepository.save(observed);

            // when
            roomCommandService.applyGameResult(JOIN_CODE, 순위(), 1);
            part.capture(CODE);

            // then
            assertThat(lockedOnMutate).isTrue();
            assertThat(lockedOnCapture).isTrue();
        }

        private Map<PlayerName, Integer> 순위() {
            return room.getPlayers().stream().collect(Collectors.toMap(Player::getName, player -> 1));
        }
    }

    @Nested
    class 되살릴_때 {

        @Test
        void JSON으로_저장했다가_되돌린_방은_원래와_같고_친구에게_알리지_않는다() throws JsonProcessingException {
            // given
            room.assignQrCode(QrCode.success("https://example.com/qr.png"));
            final RoomStateSnapshot captured = part.capture(CODE).orElseThrow();
            final ObjectMapper objectMapper = new ObjectMapper();
            final RoomStateSnapshot stored =
                    objectMapper.readValue(objectMapper.writeValueAsString(captured), part.stateType());
            part.discard(CODE);

            // when
            part.restore(CODE, stored);

            // then
            assertThat(part.capture(CODE)).contains(captured);
            verifyNoInteractions(roomPresencePublisher, delayedRoomRemovalService, qrCodeService);
        }

        @Test
        void 버리면_메모리에서_사라지고_친구에게_알리지_않는다() {
            // when
            part.discard(CODE);

            // then
            assertThat(roomRepository.existsByJoinCode(JOIN_CODE)).isFalse();
            verifyNoInteractions(roomPresencePublisher);
        }
    }

    @Nested
    class 타이머를_되살릴_때 {

        @Test
        void 최대_수명_삭제를_다시_예약하고_만들다_만_QR_코드를_다시_만든다() {
            // when
            part.resume(CODE);

            // then
            then(delayedRoomRemovalService).should().scheduleRemoveRoom(JOIN_CODE);
            then(qrCodeService).should().generateQrCodeAsync(CODE);
        }

        @Test
        void 이미_만든_QR_코드는_다시_만들지_않는다() {
            // given
            room.assignQrCode(QrCode.success("https://example.com/qr.png"));

            // when
            part.resume(CODE);

            // then
            verifyNoInteractions(qrCodeService);
        }

        @Test
        void 룰렛까지_끝난_방은_짧은_지연_뒤에_삭제한다() {
            // given
            room.showRoulette();
            room.finishRoulette();

            // when
            part.resume(CODE);

            // then
            then(delayedRoomRemovalService).should().scheduleRemoveFinishedRoom(JOIN_CODE);
            verifyNoMoreInteractions(delayedRoomRemovalService);
            verifyNoInteractions(qrCodeService);
        }
    }
}
