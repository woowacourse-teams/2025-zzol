package coffeeshout.global.ownership;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import jakarta.servlet.FilterChain;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RoomRequestForwardingFilterTest {

    private final RoomOwnership roomOwnership = mock(RoomOwnership.class);
    private final FilterChain chain = mock(FilterChain.class);
    private RoomRequestForwardingFilter filter;

    @BeforeEach
    void setUp() {
        filter = new RoomRequestForwardingFilter(
                roomOwnership, new RoomForwardingProperties(Duration.ofSeconds(1), Duration.ofSeconds(1)));
        given(roomOwnership.ownerUrl(anyString())).willReturn(Optional.empty());
    }

    @ParameterizedTest
    @CsvSource({
        "GET, /rooms/ABCD/players, , ABCD",
        "POST, /rooms/ABCD, , ABCD",
        "GET, /rooms/nickname/random, joinCode=ABCD, ABCD",
        "GET, /minigames/scores, joinCode=ABCD&miniGameType=CARD_GAME, ABCD",
        "GET, /rooms/minigames/selected, joinCode=ABCD, ABCD"
    })
    void 방_참여_코드가_담긴_요청은_방을_가진_인스턴스를_찾는다(String method, String path, String query, String joinCode) throws Exception {
        // given
        final MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setQueryString(query);

        // when
        filter.doFilter(request, new MockHttpServletResponse(), chain);

        // then
        then(roomOwnership).should().ownerUrl(joinCode);
    }

    @ParameterizedTest
    @CsvSource({"POST, /rooms", "GET, /rooms/minigames", "OPTIONS, /rooms/ABCD/players"})
    void 방_참여_코드가_없거나_사전_요청이면_넘기지_않는다(String method, String path) throws Exception {
        // when
        filter.doFilter(new MockHttpServletRequest(method, path), new MockHttpServletResponse(), chain);

        // then
        then(roomOwnership).should(never()).ownerUrl(anyString());
    }

    @Test
    void 이미_넘겨받은_요청은_다시_넘기지_않는다() throws Exception {
        // given
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/rooms/ABCD/players");
        request.addHeader(RoomRequestForwardingFilter.FORWARDED_HEADER, "1");

        // when
        filter.doFilter(request, new MockHttpServletResponse(), chain);

        // then
        then(roomOwnership).should(never()).ownerUrl(anyString());
    }
}
