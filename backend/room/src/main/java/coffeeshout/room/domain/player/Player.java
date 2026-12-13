package coffeeshout.room.domain.player;

import coffeeshout.gamecommon.Gamer;
import coffeeshout.room.domain.RoomStateSnapshot.PlayerState;
import coffeeshout.room.domain.roulette.Probability;
import java.util.Objects;
import lombok.Getter;

@Getter
public class Player {

    private final PlayerName name;
    private final Long userId;
    private PlayerType playerType;
    private Boolean isReady;
    private Integer colorIndex;
    private Probability probability;

    private Player(PlayerName name, Long userId, Boolean isReady, PlayerType playerType) {
        this.name = name;
        this.userId = userId;
        this.playerType = playerType;
        this.isReady = isReady;
    }

    public static Player createHost(PlayerName name) {
        return new Player(name, null, true, PlayerType.HOST);
    }

    public static Player createHost(PlayerName name, Long userId) {
        return new Player(name, userId, true, PlayerType.HOST);
    }

    public static Player createGuest(PlayerName name) {
        return new Player(name, null, false, PlayerType.GUEST);
    }

    public static Player createGuest(PlayerName name, Long userId) {
        return new Player(name, userId, false, PlayerType.GUEST);
    }

    /**
     * 스냅샷에 담긴 상태 그대로 플레이어를 다시 만든다(ADR-0042).
     */
    public static Player restore(PlayerState state) {
        final Player player =
                new Player(new PlayerName(state.name()), state.userId(), state.isReady(), state.playerType());
        player.colorIndex = state.colorIndex();
        player.probability = new Probability(state.probability());
        return player;
    }

    public PlayerState toState() {
        return new PlayerState(name.value(), userId, playerType, isReady, colorIndex, probability.value());
    }

    public boolean sameName(PlayerName playerName) {
        return Objects.equals(name, playerName);
    }

    public void updateReadyState(Boolean isReady) {
        this.isReady = isReady;
    }

    public void updateProbability(Probability probability) {
        this.probability = probability;
    }

    public void promote() {
        this.playerType = PlayerType.HOST;
        this.isReady = true;
    }

    public void assignColorIndex(int colorIndex) {
        this.colorIndex = colorIndex;
    }

    public Gamer toGamer() {
        return Gamer.of(name.value(), userId, colorIndex);
    }

    @Override
    public boolean equals(final Object object) {
        if (this == object) {
            return true;
        }
        if (!(object instanceof Player player)) {
            return false;
        }
        return Objects.equals(name, player.name);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(name);
    }
}
