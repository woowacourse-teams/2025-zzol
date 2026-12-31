package coffeeshout.game.snapshot;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.Playable;
import coffeeshout.global.redis.room.RoomSnapshotPart;
import coffeeshout.minigame.application.GameSessionService;
import coffeeshout.minigame.domain.GameSession;
import coffeeshout.minigame.domain.GameSessionSnapshot;
import coffeeshout.minigame.domain.GameSessionStatus;
import coffeeshout.wormgame.application.WormGameService;
import coffeeshout.wormgame.domain.WormGame;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class GameSessionSnapshotPart implements RoomSnapshotPart<GameState> {

    private final GameSessionService gameSessionService;
    private final WormGameService wormGameService;

    @Override
    public String name() {
        return "game";
    }

    @Override
    public Class<GameState> stateType() {
        return GameState.class;
    }

    @Override
    public Optional<GameState> capture(String joinCode) {
        return gameSessionService.findSession(new JoinCode(joinCode)).flatMap(this::capture);
    }

    @Override
    public void restore(String joinCode, GameState state) {
        final Playable playingGame = state.wormGame() == null ? null : wormGameService.restore(state.wormGame());
        gameSessionService.restoreSession(state.session(), playingGame);
    }

    @Override
    public void resume(String joinCode) {
        if (gameSessionService.getSession(new JoinCode(joinCode)).getStatus() == GameSessionStatus.PLAYING) {
            wormGameService.resume(joinCode);
        }
    }

    @Override
    public void discard(String joinCode) {
        gameSessionService.deleteSession(new JoinCode(joinCode));
    }

    private Optional<GameState> capture(GameSession session) {
        final GameSessionSnapshot snapshot = session.toSnapshot();
        if (snapshot.status() != GameSessionStatus.PLAYING) {
            return Optional.of(new GameState(snapshot, null));
        }
        return session.getLastStartedGame() instanceof WormGame wormGame
                ? wormGameService.capture(wormGame).map(worm -> new GameState(snapshot, worm))
                : Optional.empty();
    }
}
