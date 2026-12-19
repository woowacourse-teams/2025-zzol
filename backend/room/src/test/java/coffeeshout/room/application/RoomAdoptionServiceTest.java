package coffeeshout.room.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import coffeeshout.fixture.RoomFixture;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.room.application.event.RoomAdoptedEvent;
import coffeeshout.room.application.service.RoomAdoptionService;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.RoomState;
import coffeeshout.room.domain.RoomStateSnapshot;
import coffeeshout.room.domain.repository.MemoryRoomRepository;
import coffeeshout.room.domain.repository.RoomStateSnapshotStore;
import java.util.Optional;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class RoomAdoptionServiceTest {

    private static final JoinCode JOIN_CODE = new JoinCode("A4BX");

    private MemoryRoomRepository roomRepository;
    private RoomStateSnapshotStore snapshotStore;
    private RoomOwnership roomOwnership;
    private ApplicationEventPublisher eventPublisher;
    private RoomAdoptionService service;
    private RoomStateSnapshot snapshot;

    @BeforeEach
    void setUp() {
        roomRepository = new MemoryRoomRepository();
        snapshotStore = mock(RoomStateSnapshotStore.class);
        roomOwnership = mock(RoomOwnership.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        service = new RoomAdoptionService(roomRepository, snapshotStore, roomOwnership, eventPublisher);
        snapshot = RoomFixture.호스트_꾹이(JOIN_CODE).toSnapshot();
    }

    @Test
    void 스냅샷이_있고_소유를_잡으면_방을_복원한다() {
        // given
        given(snapshotStore.find(JOIN_CODE)).willReturn(Optional.of(snapshot));
        given(roomOwnership.claim(JOIN_CODE.getValue())).willReturn(true);

        // when
        final Optional<Room> adopted = service.adoptOrView(JOIN_CODE);

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(adopted).map(Room::toSnapshot).contains(snapshot);
            softly.assertThat(roomRepository.findByJoinCode(JOIN_CODE)).isPresent();
            softly.check(() -> verify(eventPublisher).publishEvent(new RoomAdoptedEvent(JOIN_CODE, RoomState.READY)));
        });
    }

    @Test
    void 다른_인스턴스가_소유한_방은_메모리에_올리지_않고_스냅샷으로_보여_준다() {
        // given
        given(snapshotStore.find(JOIN_CODE)).willReturn(Optional.of(snapshot));
        given(roomOwnership.claim(JOIN_CODE.getValue())).willReturn(false);

        // when
        final Optional<Room> viewed = service.adoptOrView(JOIN_CODE);

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(viewed).map(Room::toSnapshot).contains(snapshot);
            softly.assertThat(roomRepository.findByJoinCode(JOIN_CODE)).isEmpty();
            softly.check(() -> verify(eventPublisher, never()).publishEvent(any()));
        });
    }

    @Test
    void 스냅샷이_없으면_소유를_잡지_않는다() {
        // given
        given(snapshotStore.find(JOIN_CODE)).willReturn(Optional.empty());

        // when
        final Optional<Room> adopted = service.adoptOrView(JOIN_CODE);

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(adopted).isEmpty();
            softly.check(() -> verify(roomOwnership, never()).claim(anyString()));
        });
    }

    @Test
    void 이미_메모리에_있는_방은_다시_복원하지_않는다() {
        // given
        given(snapshotStore.find(JOIN_CODE)).willReturn(Optional.of(snapshot));
        final Room room = roomRepository.save(RoomFixture.호스트_꾹이(JOIN_CODE));

        // when
        final Optional<Room> adopted = service.adoptOrView(JOIN_CODE);

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(adopted).containsSame(room);
            softly.check(() -> verify(roomOwnership, never()).claim(anyString()));
            softly.check(() -> verify(eventPublisher, never()).publishEvent(any()));
        });
    }

    @Test
    void 소유를_잡은_뒤_스냅샷이_사라졌으면_소유를_반납한다() {
        // given
        given(snapshotStore.find(JOIN_CODE)).willReturn(Optional.of(snapshot)).willReturn(Optional.empty());
        given(roomOwnership.claim(JOIN_CODE.getValue())).willReturn(true);

        // when
        service.adoptOrView(JOIN_CODE);

        // then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(roomRepository.findByJoinCode(JOIN_CODE)).isEmpty();
            softly.check(() -> verify(roomOwnership).release(JOIN_CODE.getValue()));
        });
    }

    @Test
    void 복원에_실패하면_소유를_반납한다() {
        // given
        given(roomOwnership.claim(JOIN_CODE.getValue())).willReturn(true);
        final RoomStateSnapshot broken = new RoomStateSnapshot(
                snapshot.joinCode(),
                snapshot.hostName(),
                snapshot.roomState(),
                snapshot.adjustmentWeight(),
                snapshot.qrCodeUrl(),
                snapshot.qrCodeStatus(),
                null);
        given(snapshotStore.find(JOIN_CODE)).willReturn(Optional.of(broken));

        // when & then
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThatThrownBy(() -> service.adoptOrView(JOIN_CODE)).isInstanceOf(RuntimeException.class);
            softly.check(() -> verify(roomOwnership).release(JOIN_CODE.getValue()));
        });
    }
}
