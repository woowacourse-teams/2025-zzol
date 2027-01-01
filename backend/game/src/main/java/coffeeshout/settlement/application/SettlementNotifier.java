package coffeeshout.settlement.application;

import coffeeshout.settlement.event.SeasonRankUpdatedEvent;
import coffeeshout.settlement.ui.response.SeasonRankMessage;
import coffeeshout.websocket.LoggingSimpMessagingTemplate;
import coffeeshout.websocket.docs.WsTopic;
import coffeeshout.websocket.ui.WebSocketResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 순위 변동을 방의 WebSocket 토픽으로 뿌린다. 모든 인스턴스가 이벤트를 받지만 방 토픽은 그 방을 가진
 * 인스턴스만 보내므로 알림은 한 번 나간다. 방이 이미 닫혔으면 나가지 않는다(#1610, ADR-0042).
 */
@Component
@RequiredArgsConstructor
public class SettlementNotifier {

    public static final String SETTLEMENT_DESTINATION_FORMAT = "/topic/room/%s/settlement";

    private final LoggingSimpMessagingTemplate messagingTemplate;

    @WsTopic(
            path = "/room/{joinCode}/settlement",
            payload = SeasonRankMessage.class,
            description = "미니게임 시즌 정산 완료 시 순위 변동 브로드캐스트")
    public void notifyRankUpdated(SeasonRankUpdatedEvent event) {
        messagingTemplate.convertAndSend(
                String.format(SETTLEMENT_DESTINATION_FORMAT, event.joinCode()),
                WebSocketResponse.success(SeasonRankMessage.from(event)));
    }
}
