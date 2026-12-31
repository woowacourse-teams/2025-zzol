package coffeeshout.minigame.event;

import static coffeeshout.support.ExceptionAssertions.assertCoffeeShoutException;
import static org.assertj.core.api.Assertions.assertThatCode;

import coffeeshout.GameModuleIntegrationTest;
import coffeeshout.fixture.GamerFixture;
import coffeeshout.fixture.TestDataHelper;
import coffeeshout.gamecommon.Gamer;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.global.redis.RoomOwnerKey;
import coffeeshout.minigame.domain.MiniGameType;
import coffeeshout.minigame.event.dto.MiniGameFinishedEvent;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 저장 여부는 {@code @EventListener}의 condition이 정하므로 실제 발행 경로로 확인한다. 미니게임 엔티티가 없는 방이라
 * 리스너가 실행되면 예외가 발행자까지 올라온다. 저장에 성공하는 경로는 게임별 통합 테스트가 확인한다.
 */
class MiniGameResultSaveEventListenerIntegrationTest extends GameModuleIntegrationTest {

    private static final JoinCode JOIN_CODE = new JoinCode("SAV3");

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private TestDataHelper testDataHelper;

    private MiniGameFinishedEvent event;

    @BeforeEach
    void setUp() {
        final List<Gamer> gamers = GamerFixture.꾹이_루키_엠제이_한스();
        testDataHelper.게임_시작_준비된_방_생성(JOIN_CODE, gamers);
        event = new MiniGameFinishedEvent(JOIN_CODE.getValue(), MiniGameType.CARD_GAME.name(), 순위(gamers), 1);
    }

    @Test
    void 방을_가진_인스턴스의_게임_결과는_저장을_시도한다() {
        assertCoffeeShoutException(() -> eventPublisher.publishEvent(event), GlobalErrorCode.INTERNAL_SERVER_ERROR);
    }

    @Test
    void 방을_잃은_인스턴스의_게임_결과는_저장하지도_처리_완료로_남기지도_않는다() {
        // given
        stringRedisTemplate.opsForHash().put(RoomOwnerKey.VALUE, JOIN_CODE.getValue(), "http://10.0.0.2:8080#99");

        // when & then
        SoftAssertions.assertSoftly(softly -> {
            softly.check(() ->
                    assertThatCode(() -> eventPublisher.publishEvent(event)).doesNotThrowAnyException());
            softly.assertThat(stringRedisTemplate.hasKey("minigame:result:done:" + event.eventId()))
                    .isFalse();
        });
    }

    private Map<String, Integer> 순위(List<Gamer> gamers) {
        return IntStream.range(0, gamers.size())
                .boxed()
                .collect(Collectors.toMap(index -> gamers.get(index).getName(), index -> index + 1));
    }
}
