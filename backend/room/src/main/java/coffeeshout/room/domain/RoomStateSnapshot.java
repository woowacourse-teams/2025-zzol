package coffeeshout.room.domain;

import coffeeshout.room.domain.player.PlayerType;
import java.util.List;

/**
 * 방을 다시 만들 수 있을 만큼의 상태를 담은 값. 방을 소유한 인스턴스가 내려가도 다른 인스턴스가
 * 이 값으로 방을 복원한다(ADR-0042).
 *
 * <p>게임 대기열과 게임 결과는 GameSession이 소유하므로 여기 없다.
 */
public record RoomStateSnapshot(
        String joinCode,
        String hostName,
        RoomState roomState,
        double adjustmentWeight,
        String qrCodeUrl,
        QrCodeStatus qrCodeStatus,
        List<PlayerState> players) {

    public record PlayerState(
            String name,
            Long userId,
            PlayerType playerType,
            Boolean isReady,
            Integer colorIndex,
            Integer probability) {}
}
