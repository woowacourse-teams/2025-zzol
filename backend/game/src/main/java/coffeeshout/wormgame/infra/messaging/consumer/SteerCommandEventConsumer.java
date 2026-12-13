package coffeeshout.wormgame.infra.messaging.consumer;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.exception.custom.BusinessException;
import coffeeshout.minigame.application.GameSessionService;
import coffeeshout.wormgame.application.WormGameService;
import coffeeshout.wormgame.domain.WormGameErrorCode;
import coffeeshout.wormgame.domain.event.SteerCommandEvent;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class SteerCommandEventConsumer implements Consumer<SteerCommandEvent> {

    private final GameSessionService gameSessionService;
    private final WormGameService wormGameService;

    @Override
    public void accept(SteerCommandEvent event) {
        // 방을 소유한 인스턴스만 이 이벤트를 받는다(ADR-0041). 그래도 방 생성 직후나 삭제 직후에는 세션이 없을 수 있다.
        // 그때는 조용히 건너뛴다 — 9인×10Hz 조향을 예외·로그로 처리하면 초당 90건 스팸이 된다.
        if (gameSessionService.findSession(new JoinCode(event.joinCode())).isEmpty()) {
            return;
        }
        try {
            wormGameService.steer(event.joinCode(), event.playerName(), event.angle(), event.seq());
        } catch (BusinessException e) {
            if (e.getErrorCode() == WormGameErrorCode.NOT_PLAYING_STATE) {
                // DESCRIPTION·PREPARE 6초 동안의 조준 드래그는 정상 입력이다 — 같은 스팸 이유로 debug
                log.debug("PLAYING 아님 — 조향 무시: joinCode={}", event.joinCode());
                return;
            }
            log.warn("조향 처리 중 상태 오류: eventId={}, joinCode={}", event.eventId(), event.joinCode(), e);
        } catch (Exception e) {
            log.error("조향 처리 실패: eventId={}, joinCode={}", event.eventId(), event.joinCode(), e);
        }
    }
}
