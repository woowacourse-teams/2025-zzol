package coffeeshout.wormgame.domain;

import java.util.List;

public record WormStateSnapshot(
        String name,
        Long userId,
        Integer colorIndex,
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
