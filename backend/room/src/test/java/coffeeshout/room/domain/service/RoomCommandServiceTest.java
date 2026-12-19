package coffeeshout.room.domain.service;

import static coffeeshout.support.ExceptionAssertions.assertCoffeeShoutException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.tuple;

import coffeeshout.RoomModuleServiceTest;
import coffeeshout.fixture.TestDataHelper;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.room.application.service.RoomCommandService;
import coffeeshout.room.application.service.RoomQueryService;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.RoomErrorCode;
import coffeeshout.room.domain.RoomState;
import coffeeshout.room.domain.RoomStateSnapshot;
import coffeeshout.room.domain.RoomStateSnapshot.PlayerState;
import coffeeshout.room.domain.player.PlayerName;
import coffeeshout.room.domain.repository.RoomRepository;
import coffeeshout.room.domain.repository.RoomStateSnapshotStore;
import java.time.Duration;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;

class RoomCommandServiceTest extends RoomModuleServiceTest {

    @Autowired
    JoinCodeGenerator joinCodeGenerator;

    @Autowired
    RoomCommandService roomCommandService;

    @Autowired
    RoomQueryService roomQueryService;

    @Autowired
    TestDataHelper testDataHelper;

    JoinCode joinCode;

    @BeforeEach
    void setUp() {
        joinCode = joinCodeGenerator.generate();
    }

    @Nested
    class 방_생성 {

        @Test
        void 방을_생성한다() {
            // given
            PlayerName hostName = new PlayerName("호스트");

            // when
            Room room = roomCommandService.saveIfAbsentRoom(joinCode, hostName, 0.7);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(room.getJoinCode()).isEqualTo(joinCode);
                softly.assertThat(room.getPlayers()).hasSize(1);
                softly.assertThat(room.getPlayers().getFirst().getName()).isEqualTo(hostName);
            });
        }

        @Test
        void 이미_존재하는_조인코드로_방을_생성하면_저장하지_않는다() {
            // given
            PlayerName hostName1 = new PlayerName("호스트1");
            PlayerName hostName2 = new PlayerName("호스트2");

            // when
            roomCommandService.saveIfAbsentRoom(joinCode, hostName1, 0.7);
            roomCommandService.saveIfAbsentRoom(joinCode, hostName2, 0.7);

            // then
            Room room = roomQueryService.getByJoinCode(joinCode);
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(room.getPlayers()).hasSize(1);
                softly.assertThat(room.getPlayers().getFirst().getName()).isEqualTo(hostName1);
            });
        }
    }

    @Nested
    class QR_코드_할당 {

        @Test
        void 존재하는_방에_QR_코드를_할당한다() {
            // given
            roomCommandService.saveIfAbsentRoom(joinCode, new PlayerName("호스트"), 0.7);

            // when
            roomCommandService.assignQrCode(joinCode, "data:image/png;base64,QR");

            // then
            Room room = roomQueryService.getByJoinCode(joinCode);
            assertThat(room.getQrCode().isSuccess()).isTrue();
        }

        @Test
        void 존재하지_않는_방의_QR_SUCCESS_이벤트는_예외없이_무시한다() {
            // given - 비동기 QR 생성 완료 전에 방이 제거된 경우(늦게 도착한 이벤트)
            JoinCode unknownCode = joinCodeGenerator.generate();

            // when & then - 멱등하게 무시한다(예외를 던져 스트림 컨슈머를 잠식하지 않는다)
            assertThatNoException()
                    .isThrownBy(() -> roomCommandService.assignQrCode(unknownCode, "data:image/png;base64,QR"));
        }

        @Test
        void 존재하지_않는_방의_QR_ERROR_이벤트는_예외없이_무시한다() {
            // given
            JoinCode unknownCode = joinCodeGenerator.generate();

            // when & then
            assertThatNoException().isThrownBy(() -> roomCommandService.assignQrCodeError(unknownCode));
        }
    }

    @Nested
    class 게스트_입장 {

        @Test
        void 게스트가_방에_입장한다() {
            // given
            PlayerName hostName = new PlayerName("호스트");
            PlayerName guestName = new PlayerName("게스트");

            roomCommandService.saveIfAbsentRoom(joinCode, hostName, 0.7);

            // when
            Room room = roomCommandService.joinGuest(joinCode, guestName);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(room.getPlayers()).hasSize(2);
                softly.assertThat(room.getPlayers().get(1).getName()).isEqualTo(guestName);
            });
        }

        @Test
        void 여러_게스트가_순차적으로_방에_입장한다() {
            // given
            PlayerName hostName = new PlayerName("호스트");
            PlayerName guest1 = new PlayerName("게스트1");
            PlayerName guest2 = new PlayerName("게스트2");
            PlayerName guest3 = new PlayerName("게스트3");

            roomCommandService.saveIfAbsentRoom(joinCode, hostName, 0.7);

            // when
            roomCommandService.joinGuest(joinCode, guest1);
            roomCommandService.joinGuest(joinCode, guest2);
            Room room = roomCommandService.joinGuest(joinCode, guest3);

            // then
            assertThat(room.getPlayers()).hasSize(4);
            assertThat(room.getPlayers())
                    .extracting(player -> player.getName().value())
                    .containsExactly("호스트", "게스트1", "게스트2", "게스트3");
        }

        @Test
        void 존재하지_않는_조인코드로_입장하면_예외가_발생한다() {
            // given
            JoinCode invalidJoinCode = new JoinCode("ABCD");
            PlayerName guestName = new PlayerName("게스트");

            // when & then
            assertCoffeeShoutException(
                    () -> roomCommandService.joinGuest(invalidJoinCode, guestName), GlobalErrorCode.NOT_EXIST);
        }

        @Test
        void 게임_중인_방에_입장할_수_없다() {
            // given
            JoinCode existingJoinCode = joinCodeGenerator.generate();
            PlayerName guestName = new PlayerName("더미게스트");

            testDataHelper.진행중인_방_생성(existingJoinCode, new PlayerName("더미호스트"));

            // when & then
            assertCoffeeShoutException(
                    () -> roomCommandService.joinGuest(existingJoinCode, guestName),
                    RoomErrorCode.ROOM_NOT_READY_TO_JOIN);
        }

        @Test
        void 동일한_조인코드로_여러_게스트가_입장_가능() {
            // given
            PlayerName hostName = new PlayerName("호스트짱");
            JoinCode testJoinCode = joinCodeGenerator.generate();

            roomCommandService.saveIfAbsentRoom(testJoinCode, hostName, 0.7);

            // when
            roomCommandService.joinGuest(testJoinCode, new PlayerName("게스트1"));
            roomCommandService.joinGuest(testJoinCode, new PlayerName("게스트2"));
            Room result = roomCommandService.joinGuest(testJoinCode, new PlayerName("게스트3"));

            // then
            assertThat(result.getPlayers()).hasSize(4);
            assertThat(result.getPlayers().stream().map(p -> p.getName().value()))
                    .contains("호스트짱", "게스트1", "게스트2", "게스트3");
        }

        @Test
        void 최대_인원에서_입장을_하면_예외를_반환한다() {
            // given
            PlayerName hostName = new PlayerName("호스트짱");
            JoinCode testJoinCode = joinCodeGenerator.generate();

            roomCommandService.saveIfAbsentRoom(testJoinCode, hostName, 0.7);

            // 최대 9명까지니까 8명 더 넣어보기
            for (int i = 2; i <= 9; i++) {
                roomCommandService.joinGuest(testJoinCode, new PlayerName("게스트" + i));
            }

            // when & then
            assertCoffeeShoutException(
                    () -> roomCommandService.joinGuest(testJoinCode, new PlayerName("게스트10")), RoomErrorCode.ROOM_FULL);
        }

        @Test
        void 중복된_이름으로_입장할_수_없다() {
            // given
            PlayerName hostName = new PlayerName("호스트짱");
            JoinCode testJoinCode = joinCodeGenerator.generate();

            roomCommandService.saveIfAbsentRoom(testJoinCode, hostName, 0.7);
            roomCommandService.joinGuest(testJoinCode, new PlayerName("게스트"));

            // when & then
            assertCoffeeShoutException(
                    () -> roomCommandService.joinGuest(testJoinCode, new PlayerName("게스트")),
                    RoomErrorCode.DUPLICATE_PLAYER_NAME);
        }
    }

    @Nested
    class 게임_결과_적용 {

        @Test
        void 순위_맵과_라운드_수로_확률을_조정하고_SCORE_BOARD로_전이한다() {
            // given
            PlayerName hostName = new PlayerName("호스트");
            PlayerName guestName = new PlayerName("게스트");
            roomCommandService.saveIfAbsentRoom(joinCode, hostName, 0.7);
            roomCommandService.joinGuest(joinCode, guestName);

            Map<PlayerName, Integer> rankByPlayer = Map.of(hostName, 1, guestName, 2);

            // when
            roomCommandService.applyGameResult(joinCode, rankByPlayer, 5);

            // then
            Room room = roomQueryService.getByJoinCode(joinCode);
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(room.getRoomState()).isEqualTo(RoomState.SCORE_BOARD);
                softly.assertThat(room.findPlayer(hostName).getProbability().value())
                        .isLessThan(room.findPlayer(guestName).getProbability().value());
            });
        }
    }

    @Nested
    class 스냅샷 {

        @Autowired
        RoomStateSnapshotStore roomStateSnapshotStore;

        @Autowired
        RoomRepository roomRepository;

        @Autowired
        StringRedisTemplate stringRedisTemplate;

        @Value("${room.removalDelay}")
        Duration removalDelay;

        private final PlayerName 호스트 = new PlayerName("호스트");
        private final PlayerName 게스트 = new PlayerName("게스트");

        @BeforeEach
        void setUp() {
            roomCommandService.saveIfAbsentRoom(joinCode, 호스트, 0.7);
        }

        @Test
        void 방을_만들면_스냅샷을_저장한다() {
            // when
            final RoomStateSnapshot snapshot =
                    roomStateSnapshotStore.find(joinCode).orElseThrow();

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(snapshot.hostName()).isEqualTo("호스트");
                softly.assertThat(snapshot.roomState()).isEqualTo(RoomState.READY);
                softly.assertThat(snapshot.players())
                        .extracting(PlayerState::name)
                        .containsExactly("호스트");
            });
        }

        @Test
        void 방이_바뀌면_스냅샷도_바뀐다() {
            // when
            roomCommandService.joinGuest(joinCode, 게스트, 7L);

            // then
            assertThat(roomStateSnapshotStore.find(joinCode).orElseThrow().players())
                    .extracting(PlayerState::name, PlayerState::userId)
                    .containsExactly(tuple("호스트", null), tuple("게스트", 7L));
        }

        @Test
        void 게임_중이_되면_스냅샷은_시작_전_상태로_남는다() {
            // when
            roomCommandService.markPlaying(joinCode);

            // then
            assertThat(roomStateSnapshotStore.find(joinCode).orElseThrow().roomState())
                    .isEqualTo(RoomState.READY);
        }

        @Test
        void 게임_결과를_적용하면_조정된_확률을_스냅샷에_담는다() {
            // given
            roomCommandService.joinGuest(joinCode, 게스트, null);
            roomCommandService.markPlaying(joinCode);

            // when
            roomCommandService.applyGameResult(joinCode, Map.of(호스트, 1, 게스트, 2), 1);

            // then
            final RoomStateSnapshot snapshot =
                    roomStateSnapshotStore.find(joinCode).orElseThrow();
            final Room room = roomQueryService.getByJoinCode(joinCode);
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(snapshot.roomState()).isEqualTo(RoomState.SCORE_BOARD);
                softly.assertThat(snapshot.players())
                        .extracting(PlayerState::probability)
                        .containsExactly(
                                room.findPlayer(호스트).getProbability().value(),
                                room.findPlayer(게스트).getProbability().value())
                        .doesNotHaveDuplicates();
            });
        }

        @Test
        void 스냅샷은_방의_최대_수명_뒤에_만료된다() {
            // when & then
            assertThat(stringRedisTemplate.getExpire("room:snapshot:" + joinCode.getValue()))
                    .isBetween(removalDelay.toSeconds() - 10, removalDelay.toSeconds());
        }

        @Test
        void 방을_삭제하면_스냅샷도_삭제한다() {
            // when
            roomCommandService.delete(joinCode);

            // then
            assertThat(roomStateSnapshotStore.find(joinCode)).isEmpty();
        }

        @Test
        void 다른_인스턴스로_넘긴_방은_메모리에서만_내리고_최신_스냅샷을_남긴다() {
            // given
            roomCommandService.joinGuest(joinCode, 게스트, null);
            final RoomStateSnapshot current =
                    roomQueryService.getByJoinCode(joinCode).toSnapshot();
            roomStateSnapshotStore.delete(joinCode);

            // when
            roomCommandService.evict(joinCode);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(roomRepository.findByJoinCode(joinCode)).isEmpty();
                softly.assertThat(roomStateSnapshotStore.find(joinCode)).contains(current);
            });
        }

        @Test
        void 소유를_잃은_방은_스냅샷을_덮어쓰지_않고_메모리에서만_내린다() {
            // given
            final RoomStateSnapshot before =
                    roomStateSnapshotStore.find(joinCode).orElseThrow();
            roomQueryService.getByJoinCode(joinCode).joinGuest(게스트);

            // when
            roomCommandService.discard(joinCode);

            // then
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(roomRepository.findByJoinCode(joinCode)).isEmpty();
                softly.assertThat(roomStateSnapshotStore.find(joinCode)).contains(before);
            });
        }

        @Test
        void 저장된_스냅샷으로_복원한_방은_원래와_같다() {
            // given
            roomCommandService.joinGuest(joinCode, 게스트, 7L);
            final Room original = roomQueryService.getByJoinCode(joinCode);

            // when
            final Room restored =
                    Room.restore(roomStateSnapshotStore.find(joinCode).orElseThrow());

            // then
            assertThat(restored.toSnapshot()).isEqualTo(original.toSnapshot());
        }

        @Test
        void 게임_중에_플레이어가_나가면_스냅샷의_명단에서도_빠진다() {
            // given
            roomCommandService.joinGuest(joinCode, 게스트, null);
            roomCommandService.markPlaying(joinCode);

            // when
            roomCommandService.removePlayer(joinCode, 호스트);

            // then
            final RoomStateSnapshot snapshot =
                    roomStateSnapshotStore.find(joinCode).orElseThrow();
            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(snapshot.players())
                        .extracting(PlayerState::name)
                        .containsExactly("게스트");
                softly.assertThat(snapshot.hostName()).isEqualTo("게스트");
                softly.assertThat(snapshot.roomState()).isEqualTo(RoomState.READY);
            });
        }
    }
}
