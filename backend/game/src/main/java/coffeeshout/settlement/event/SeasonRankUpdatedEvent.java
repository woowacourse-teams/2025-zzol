package coffeeshout.settlement.event;

import coffeeshout.global.redis.BaseEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 정산 완료 후 방에 알리는 순위 변동 이벤트. 정산 작업 큐와 달리 이 이벤트는 기존
 * <b>브로드캐스트 스트림</b>(minigame)으로 나간다 — 정산을 처리한 인스턴스가 그 방을
 * 가지지 않았을 수 있어 모든 인스턴스에 보내고, 방을 가진 인스턴스만 알린다(ADR-0042). 알림은 유실
 * 허용이므로 eventId도 랜덤이면 충분하다(#1610).
 */
public record SeasonRankUpdatedEvent(
        String eventId, Instant timestamp, String joinCode, String seasonKey, List<RankEntry> entries)
        implements BaseEvent {

    public SeasonRankUpdatedEvent {
        entries = List.copyOf(entries);
    }

    public static SeasonRankUpdatedEvent of(String joinCode, String seasonKey, List<RankEntry> entries) {
        return new SeasonRankUpdatedEvent(UUID.randomUUID().toString(), Instant.now(), joinCode, seasonKey, entries);
    }

    public record RankEntry(String playerName, long totalPoints, String tier, int seasonRank) {}
}
