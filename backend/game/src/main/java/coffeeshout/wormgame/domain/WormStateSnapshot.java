package coffeeshout.wormgame.domain;

import coffeeshout.minigame.domain.GameSessionSnapshot.GamerSnapshot;
import java.util.List;

public record WormStateSnapshot(
        GamerSnapshot gamer,
        double x,
        double y,
        double previousX,
        double previousY,
        double angle,
        double targetAngle,
        long lastSeq,
        boolean alive,
        long deathTick,
        List<Point> trail) {}
