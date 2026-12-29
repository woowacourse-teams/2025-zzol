package coffeeshout.minigame.event;

import static org.mockito.BDDMockito.then;

import coffeeshout.gamecommon.Gamer;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.minigame.application.GameSessionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class GameSessionInitListenerTest {

    @Mock
    private GameSessionService gameSessionService;

    @InjectMocks
    private GameSessionInitListener listener;

    @Nested
    @DisplayName("방 생성 이벤트 처리")
    class OnRoomCreated {

        @Test
        @DisplayName("이벤트의 hostName으로 게스트 Gamer를 구성해 세션을 초기화한다")
        void 이벤트의_hostName으로_게스트_Gamer를_구성해_세션을_초기화한다() {
            // given
            final RoomLifecycleEvent.Created event = new RoomLifecycleEvent.Created("꾹이", "ABCD");

            // when
            listener.onRoomCreated(event);

            // then
            then(gameSessionService).should().initSession(new JoinCode("ABCD"), Gamer.guest("꾹이"));
        }
    }
}
