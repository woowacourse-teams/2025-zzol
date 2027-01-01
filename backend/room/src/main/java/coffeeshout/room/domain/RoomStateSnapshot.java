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
        List<PlayerStateSnapshot> players) {

    public record PlayerStateSnapshot(
            String name,
            Long userId,
            PlayerType playerType,
            Boolean isReady,
            Integer colorIndex,
            Integer probability) {}
}
