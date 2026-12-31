package coffeeshout.wormgame.domain;

import java.util.List;

public record WormGameSnapshot(
        WormGameState state, int playerCount, long tickCount, boolean roundOver, List<WormStateSnapshot> worms) {}
