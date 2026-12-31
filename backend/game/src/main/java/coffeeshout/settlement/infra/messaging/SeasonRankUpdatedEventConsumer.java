package coffeeshout.settlement.infra.messaging;

import coffeeshout.settlement.application.SettlementNotifier;
import coffeeshout.settlement.event.SeasonRankUpdatedEvent;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 브로드캐스트 스트림(minigame)으로 되돌아온 순위 변동 이벤트의 소비자.
 * EventDispatcher가 전 인스턴스에서 호출하고, 그중 방을 가진 인스턴스만 알림을 보낸다.
 */
@Component
@RequiredArgsConstructor
public class SeasonRankUpdatedEventConsumer implements Consumer<SeasonRankUpdatedEvent> {

    private final SettlementNotifier settlementNotifier;

    @Override
    public void accept(SeasonRankUpdatedEvent event) {
        settlementNotifier.notifyRankUpdated(event);
    }
}
