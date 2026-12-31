package coffeeshout.game.snapshot;

import coffeeshout.minigame.domain.GameSessionSnapshot;
import coffeeshout.wormgame.domain.WormGameSnapshot;
import org.jspecify.annotations.Nullable;

public record GameState(
        GameSessionSnapshot session, @Nullable WormGameSnapshot wormGame) {}
