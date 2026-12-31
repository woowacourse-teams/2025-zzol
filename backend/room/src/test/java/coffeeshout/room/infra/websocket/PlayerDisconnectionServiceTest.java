package coffeeshout.room.infra.websocket;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.room.application.service.PlayerService;
import coffeeshout.room.application.service.RoomCommandService;
import coffeeshout.room.domain.player.PlayerName;
import coffeeshout.websocket.StompSessionManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class PlayerDisconnectionServiceTest {

    @Mock
    StompSessionManager sessionManager;

    @Mock
    ApplicationEventPublisher eventPublisher;

    @InjectMocks
    PlayerDisconnectionService playerDisconnectionService;

    @Mock
    RoomCommandService roomCommandService;

    @Mock
    PlayerService playerService;

    @Test
    void cancelReady_isReady가_false로_변경된다() {
        String playerKey = "ABC4:김철수";
        String joinCode = "ABC4";
        String playerName = "김철수";

        playerDisconnectionService.cancelReady(playerKey);

        then(roomCommandService).should().readyPlayer(new JoinCode(joinCode), new PlayerName(playerName), false);
    }

    @Test
    void 연결이_끊긴_플레이어는_방을_직접_바꾸지_않고_퇴장_이벤트로_내보낸다() {
        // when
        playerDisconnectionService.handlePlayerDisconnection("ABC4:김철수", "session-1", "CLIENT_DISCONNECT");

        // then
        then(playerService).should().checkAndKickPlayer("ABC4", "김철수");
        then(roomCommandService).should(never()).removePlayer(any(), any());
    }
}
