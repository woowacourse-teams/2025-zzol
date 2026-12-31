package coffeeshout.global.redis.room;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;

import coffeeshout.global.ownership.RoomOwnership;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.RedisConnectionFailureException;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RoomSnapshotServiceTest {

    private static final String JOIN_CODE = "ABCD";
    private static final String OWNER_ID = "http://10.0.0.1:8080#2";
    private static final RoomSnapshot SNAPSHOT = new RoomSnapshot("5-0", Map.of("part", "상태"));

    @Mock
    private RoomOwnership roomOwnership;

    @Mock
    private RoomEventSubscriber roomEventSubscriber;

    @Mock
    private RoomSnapshotStore roomSnapshotStore;

    @Mock
    private ObjectProvider<RoomSnapshotPart<?>> partProvider;

    @Mock
    private RoomSnapshotPart<String> part;

    private RoomSnapshotService roomSnapshotService;

    @BeforeEach
    void setUp() {
        given(part.name()).willReturn("part");
        given(part.stateType()).willReturn(String.class);
        given(partProvider.stream()).willAnswer(invocation -> Stream.of(part));
        given(roomOwnership.takeExpiredRooms()).willReturn(Map.of(JOIN_CODE, OWNER_ID));
        roomSnapshotService = new RoomSnapshotService(
                roomOwnership, roomEventSubscriber, roomSnapshotStore, partProvider, new ObjectMapper());
    }

    @Test
    void 상태를_되돌리고_소유를_잡고_타이머를_되살린_뒤에_구독한다() {
        // given
        given(roomSnapshotStore.find(JOIN_CODE)).willReturn(Optional.of(SNAPSHOT));

        // when
        roomSnapshotService.takeOverExpiredRooms();

        // then
        final InOrder order = inOrder(part, roomOwnership, roomEventSubscriber);
        order.verify(part).restore(JOIN_CODE, "상태");
        order.verify(roomOwnership).hold(JOIN_CODE, OWNER_ID);
        order.verify(part).resume(JOIN_CODE);
        order.verify(roomEventSubscriber).subscribe(any(), argThat(offset -> "5-0".equals(offset.getOffset())));
    }

    @Test
    void 스냅샷을_읽다가_Valkey에_닿지_못하면_방을_닫지_않고_임대가_만료되게_둔다() {
        // given
        given(roomSnapshotStore.find(JOIN_CODE)).willThrow(new RedisConnectionFailureException("연결 실패"));

        // when
        roomSnapshotService.takeOverExpiredRooms();

        // then
        then(roomOwnership).should(never()).hold(any(), any());
        then(roomOwnership).should(never()).release(any(), any());
        verifyNoInteractions(roomEventSubscriber);
    }

    @Test
    void 한_방이_실패해도_나머지_방은_이어받는다() {
        // given
        final Map<String, String> taken = new LinkedHashMap<>();
        taken.put("FAIL", OWNER_ID);
        taken.put(JOIN_CODE, OWNER_ID);
        given(roomOwnership.takeExpiredRooms()).willReturn(taken);
        given(roomSnapshotStore.find("FAIL")).willThrow(new RedisConnectionFailureException("연결 실패"));
        given(roomSnapshotStore.find(JOIN_CODE)).willReturn(Optional.of(SNAPSHOT));

        // when
        roomSnapshotService.takeOverExpiredRooms();

        // then
        then(roomOwnership).should().hold(JOIN_CODE, OWNER_ID);
    }

    @Test
    void 스냅샷에_없는_상태가_있으면_방을_닫는다() {
        // given
        given(roomSnapshotStore.find(JOIN_CODE)).willReturn(Optional.of(new RoomSnapshot("5-0", Map.of())));

        // when
        roomSnapshotService.takeOverExpiredRooms();

        // then
        then(part).should(never()).restore(any(), any());
        then(roomOwnership).should().release(JOIN_CODE, OWNER_ID);
    }

    @Test
    void 타이머를_되살리지_못해도_방의_이벤트는_처리한다() {
        // given
        given(roomSnapshotStore.find(JOIN_CODE)).willReturn(Optional.of(SNAPSHOT));
        willThrow(new IllegalStateException("의도된 실패")).given(part).resume(JOIN_CODE);

        // when
        roomSnapshotService.takeOverExpiredRooms();

        // then
        then(roomEventSubscriber).should().subscribe(any(), any());
    }

    @Test
    void 한_방을_저장하지_못해도_나머지_방은_저장한다() {
        // given
        final RoomEventSubscriber subscriber = mock(RoomEventSubscriber.class);
        given(subscriber.subscribedJoinCodes()).willReturn(new LinkedHashSet<>(List.of("FAIL", JOIN_CODE)));
        given(subscriber.readBetweenEvents(any(), any())).willAnswer(invocation -> {
            if ("FAIL".equals(invocation.getArgument(0))) {
                throw new IllegalStateException("의도된 실패");
            }
            return Optional.empty();
        });

        // when
        new RoomSnapshotService(roomOwnership, subscriber, roomSnapshotStore, partProvider, new ObjectMapper())
                .saveSnapshots();

        // then
        then(subscriber).should().readBetweenEvents(argThat(JOIN_CODE::equals), any());
    }
}
