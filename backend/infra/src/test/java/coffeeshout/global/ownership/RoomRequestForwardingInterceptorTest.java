package coffeeshout.global.ownership;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.HandlerMapping;

class RoomRequestForwardingInterceptorTest {

    private static final String OWNER = "http://owner:8080";
    private static final String ORIGIN = "https://zzol.test";
    private static final String LOCAL = "이 인스턴스가 처리";

    private final RoomOwnership roomOwnership = mock(RoomOwnership.class);
    private MockRestServiceServer owner;
    private RoomRequestForwardingInterceptor interceptor;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        final RestClient.Builder restClient = RestClient.builder();
        owner = MockRestServiceServer.bindTo(restClient).build();
        interceptor = new RoomRequestForwardingInterceptor(roomOwnership, restClient.build());
        mockMvc = MockMvcBuilders.standaloneSetup(new RoomControllerStub())
                .addInterceptors(interceptor)
                .build();
        given(roomOwnership.ownerUrl(anyString())).willReturn(Optional.empty());
        given(roomOwnership.ownerUrl("ABCD")).willReturn(Optional.of(OWNER));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/rooms/ABCD/players", "/rooms/check-joinCode?joinCode=ABCD"})
    void 경로나_쿼리의_참여_코드로_방을_가진_인스턴스에_넘긴다(String uri) throws Exception {
        // given
        owner.expect(requestTo(OWNER + uri))
                .andExpect(header(RoomRequestForwardingInterceptor.FORWARDED_HEADER, "1"))
                .andRespond(withStatus(HttpStatus.OK).body("owner"));

        // when & then
        mockMvc.perform(get(uri)).andExpect(MockMvcResultMatchers.content().string("owner"));
        owner.verify();
    }

    @Test
    void 요청의_본문과_헤더를_보내고_응답의_상태와_본문을_그대로_돌려준다() throws Exception {
        // given
        owner.expect(requestTo(OWNER + "/rooms/ABCD"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer token"))
                .andExpect(content().json("{\"playerName\":\"guest\"}"))
                .andRespond(withStatus(HttpStatus.CONFLICT).body("{\"code\":\"FULL\"}"));

        // when & then
        mockMvc.perform(post("/rooms/ABCD")
                        .header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerName\":\"guest\"}"))
                .andExpect(MockMvcResultMatchers.status().isConflict())
                .andExpect(MockMvcResultMatchers.content().string("{\"code\":\"FULL\"}"));
        owner.verify();
    }

    @Test
    void CORS_응답은_요청을_받은_인스턴스만_붙인다() throws Exception {
        // given
        owner.expect(requestTo(OWNER + "/rooms/ABCD/players"))
                .andExpect(headerDoesNotExist("Origin"))
                .andRespond(withStatus(HttpStatus.OK));

        // when & then
        mockMvc.perform(get("/rooms/ABCD/players").header("Origin", ORIGIN))
                .andExpect(MockMvcResultMatchers.header().stringValues("Access-Control-Allow-Origin", ORIGIN));
    }

    @Test
    void 방을_가진_인스턴스에_닿지_못하면_503을_돌려준다() throws Exception {
        // given
        owner.expect(requestTo(OWNER + "/rooms/ABCD/players")).andRespond(withException(new IOException("연결 실패")));

        // when & then
        mockMvc.perform(get("/rooms/ABCD/players"))
                .andExpect(MockMvcResultMatchers.status().isServiceUnavailable());
    }

    @Test
    void 이_인스턴스가_가진_방이면_직접_처리한다() throws Exception {
        // given
        given(roomOwnership.owns("ABCD")).willReturn(true);

        // when & then
        mockMvc.perform(get("/rooms/ABCD/players"))
                .andExpect(MockMvcResultMatchers.content().string(LOCAL));
    }

    @Test
    void 이미_넘겨받은_요청은_다시_넘기지_않는다() throws Exception {
        mockMvc.perform(get("/rooms/ABCD/players").header(RoomRequestForwardingInterceptor.FORWARDED_HEADER, "1"))
                .andExpect(MockMvcResultMatchers.content().string(LOCAL));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/rooms/ZZZZ/players", "/rooms/check-joinCode"})
    void 소유_기록이_없거나_참여_코드가_없으면_직접_처리한다(String uri) throws Exception {
        mockMvc.perform(get(uri)).andExpect(MockMvcResultMatchers.content().string(LOCAL));
    }

    @Test
    void 사전_요청은_넘기지_않는다() throws Exception {
        // given
        final MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", "/rooms/ABCD/players");
        request.addHeader("Origin", ORIGIN);
        request.addHeader("Access-Control-Request-Method", "GET");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("joinCode", "ABCD"));

        // when
        final boolean handledHere = interceptor.preHandle(request, new MockHttpServletResponse(), new Object());

        // then
        assertThat(handledHere).isTrue();
    }

    @RestController
    @CrossOrigin(ORIGIN)
    static class RoomControllerStub {

        @GetMapping(value = "/rooms/{joinCode}/players", produces = "text/plain;charset=UTF-8")
        String players(@PathVariable String joinCode) {
            return LOCAL;
        }

        @PostMapping("/rooms/{joinCode}")
        String join(@PathVariable String joinCode) {
            return LOCAL;
        }

        @GetMapping(value = "/rooms/check-joinCode", produces = "text/plain;charset=UTF-8")
        String check(@RequestParam(required = false) String joinCode) {
            return LOCAL;
        }
    }
}
