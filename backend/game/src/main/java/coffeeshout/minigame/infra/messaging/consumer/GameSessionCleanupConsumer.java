package coffeeshout.minigame.infra.messaging.consumer;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.global.ownership.RoomOwnershipLostEvent;
import coffeeshout.minigame.application.GameSessionService;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 방 삭제 시 GameSession을 정리한다(ADR-0025 결정 6 — 생명주기 자동 관리).
 *
 * <p>GameSession은 인스턴스 로컬 저장소에 있으므로 정리도 생성과 동일한 Stream 경로를 타야
 * 세션을 소유한 인스턴스에 도달한다. {@code deleteSession}은 세션이 없어도 안전하다(멱등).
 * 방을 잃은 인스턴스는 그 스트림을 더 읽지 않으므로 {@link RoomOwnershipLostEvent}로 따로 지운다(ADR-0042).
 */
@Component
@RequiredArgsConstructor
public class GameSessionCleanupConsumer implements Consumer<RoomLifecycleEvent.Removed> {

    private final GameSessionService gameSessionService;

    @Override
    public void accept(RoomLifecycleEvent.Removed event) {
        gameSessionService.deleteSession(new JoinCode(event.joinCode()));
    }

    @EventListener
    public void deleteLostSession(RoomOwnershipLostEvent event) {
        gameSessionService.deleteSession(new JoinCode(event.joinCode()));
    }
}
