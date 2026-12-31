package coffeeshout.room.domain;

import coffeeshout.room.domain.player.PlayerType;
import java.util.List;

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
