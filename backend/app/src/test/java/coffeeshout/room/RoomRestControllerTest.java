package coffeeshout.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import coffeeshout.cardgame.domain.CardGame;
import coffeeshout.cardgame.domain.card.CardGameRandomDeckGenerator;
import coffeeshout.fixture.RoomFixture;
import coffeeshout.gamecommon.Gamer;
import coffeeshout.gamecommon.JoinCode;
import coffeeshout.minigame.domain.GameSession;
import coffeeshout.minigame.domain.GameSessionRepository;
import coffeeshout.minigame.domain.MiniGameType;
import coffeeshout.minigame.ui.response.RemainingMiniGameResponse;
import coffeeshout.racinggame.domain.RacingGame;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.RoomState;
import coffeeshout.room.domain.repository.RoomRepository;
import coffeeshout.room.ui.request.RoomEnterRequest;
import coffeeshout.room.ui.request.UpdateRoomSettingsRequest;
import coffeeshout.room.ui.response.GuestNameExistResponse;
import coffeeshout.room.ui.response.JoinCodeExistResponse;
import coffeeshout.room.ui.response.PlayerResponse;
import coffeeshout.room.ui.response.RoomCreateResponse;
import coffeeshout.room.ui.response.RoomEnterResponse;
import coffeeshout.support.app.IntegrationTestSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
@DisplayName("RoomRestController 통합 테스트")
class RoomRestControllerTest extends IntegrationTestSupport {

    private static final String INVALID_JOIN_CODE = "XXXX";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    RoomRepository roomRepository;

    @Autowired
    GameSessionRepository gameSessionRepository;

    @Nested
    @DisplayName("방 생성 테스트")
    class CreateRoomTest {

        @Test
        void 정상적인_방_생성_요청_시_방이_생성되고_응답을_반환한다() throws Exception {
            // given
            RoomEnterRequest request = new RoomEnterRequest("테스트유저");

            // when & then
            String response = mockMvc.perform(post("/rooms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.joinCode").exists())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            RoomCreateResponse roomCreateResponse = objectMapper.readValue(response, RoomCreateResponse.class);
            assertThat(roomRepository.existsByJoinCode(new JoinCode(roomCreateResponse.joinCode())))
                    .isTrue();
            assertThat(roomCreateResponse.roomSessionToken()).isNotBlank();
        }

        @Test
        void 방을_만든_직후에_선택된_미니게임을_조회할_수_있다() throws Exception {
            // given
            final String response = mockMvc.perform(post("/rooms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new RoomEnterRequest("테스트유저"))))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            final String joinCode =
                    objectMapper.readValue(response, RoomCreateResponse.class).joinCode();

            // when & then
            mockMvc.perform(get("/rooms/minigames/selected").param("joinCode", joinCode))
                    .andExpect(status().isOk());
        }

        @Test
        void 플레이어_이름이_없는_경우_400_에러를_반환한다() throws Exception {
            // given
            RoomEnterRequest request = new RoomEnterRequest(null);

            // when & then
            mockMvc.perform(post("/rooms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("방 입장 Validation 테스트")
    class EnterRoomValidationTest {

        @ParameterizedTest
        @NullAndEmptySource
        void 플레이어_이름이_없거나_빈값인_경우_400_에러를_반환한다(String invalidPlayerName) throws Exception {
            // given
            RoomEnterRequest request = new RoomEnterRequest(invalidPlayerName);

            // when & then - Validation 실패는 비동기 처리 전에 발생
            mockMvc.perform(post("/rooms/{joinCode}", "ANYCODE")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("방 입장 비즈니스 로직 테스트")
    class EnterRoomBusinessTest {

        @Test
        void 존재하는_방에_정상적으로_입장할_수_있다() throws Exception {
            // given - 먼저 방을 생성
            RoomEnterRequest createRequest = new RoomEnterRequest("호스트");

            String createResponse = mockMvc.perform(post("/rooms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(createRequest)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            RoomCreateResponse roomCreateResponse = objectMapper.readValue(createResponse, RoomCreateResponse.class);
            String joinCode = roomCreateResponse.joinCode();

            // given - 게스트 입장 요청
            RoomEnterRequest enterRequest = new RoomEnterRequest("게스트");

            // when & then - 비동기 테스트
            var result = mockMvc.perform(post("/rooms/{joinCode}", joinCode)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(enterRequest)))
                    .andExpect(request().asyncStarted())
                    .andReturn();

            String enterResponse = mockMvc.perform(asyncDispatch(result))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.joinCode").value(joinCode))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            RoomEnterResponse roomEnterResponse = objectMapper.readValue(enterResponse, RoomEnterResponse.class);
            Room room = roomRepository.findByJoinCode(new JoinCode(joinCode)).get();

            assertThat(roomEnterResponse.joinCode()).isEqualTo(joinCode);
            assertThat(roomEnterResponse.roomSessionToken()).isNotBlank();
            assertThat(room.getPlayers())
                    .extracting(player -> player.getName().value())
                    .containsExactlyInAnyOrder("호스트", "게스트");
            assertThat(room.getPlayers()).hasSize(2);
        }

        @Test
        void 존재하지_않는_방_코드로_입장_시도_시_404_에러를_반환한다() throws Exception {
            // given
            RoomEnterRequest request = new RoomEnterRequest("테스트유저");

            // when & then - 비동기 테스트
            var result = mockMvc.perform(post("/rooms/{joinCode}", INVALID_JOIN_CODE)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(request().asyncStarted())
                    .andReturn();

            mockMvc.perform(asyncDispatch(result)).andExpect(status().isNotFound());
        }

        @Test
        void 중복된_플레이어_이름으로_입장_시도_시_409_에러를_반환한다() throws Exception {
            // given - 먼저 방을 생성
            RoomEnterRequest createRequest = new RoomEnterRequest("호스트");

            String createResponse = mockMvc.perform(post("/rooms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(createRequest)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            RoomCreateResponse roomCreateResponse = objectMapper.readValue(createResponse, RoomCreateResponse.class);
            String joinCode = roomCreateResponse.joinCode();

            // given - 중복된 플레이어 이름으로 입장 요청
            RoomEnterRequest enterRequest = new RoomEnterRequest("호스트");

            // when & then - 비동기 테스트
            var result = mockMvc.perform(post("/rooms/{joinCode}", joinCode)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(enterRequest)))
                    .andExpect(request().asyncStarted())
                    .andReturn();

            mockMvc.perform(asyncDispatch(result)).andExpect(status().isConflict());
        }

        @Test
        void 방이_가득_찬_경우_입장_시도_시_409_에러를_반환한다() throws Exception {
            // given - 먼저 방을 생성
            RoomEnterRequest createRequest = new RoomEnterRequest("호스트");

            String createResponse = mockMvc.perform(post("/rooms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(createRequest)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            RoomCreateResponse roomCreateResponse = objectMapper.readValue(createResponse, RoomCreateResponse.class);
            String joinCode = roomCreateResponse.joinCode();

            // given - 8명의 게스트 입장 (호스트 1명 + 게스트 8명 = 총 9명)
            for (int i = 1; i <= 8; i++) {
                RoomEnterRequest enterRequest = new RoomEnterRequest("게스트" + i);

                var result = mockMvc.perform(post("/rooms/{joinCode}", joinCode)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(enterRequest)))
                        .andExpect(request().asyncStarted())
                        .andReturn();

                mockMvc.perform(asyncDispatch(result)).andExpect(status().isOk());
            }

            // given - 9번째 게스트 입장 시도 (정원 초과: 호스트 1명 + 게스트 9명 = 총 10명)
            RoomEnterRequest overflowRequest = new RoomEnterRequest("초과유저");

            // when & then - 비동기 테스트
            var result = mockMvc.perform(post("/rooms/{joinCode}", joinCode)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(overflowRequest)))
                    .andExpect(request().asyncStarted())
                    .andReturn();

            mockMvc.perform(asyncDispatch(result)).andExpect(status().isConflict());
        }
    }

    @Nested
    @DisplayName("방 코드 존재 확인 테스트")
    class CheckJoinCodeTest {

        @Test
        void 존재하는_방_코드_확인_시_true를_반환한다() throws Exception {
            // given - 방 생성
            RoomEnterRequest request = new RoomEnterRequest("테스트유저");

            String createResponse = mockMvc.perform(post("/rooms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            RoomCreateResponse roomCreateResponse = objectMapper.readValue(createResponse, RoomCreateResponse.class);
            String joinCode = roomCreateResponse.joinCode();

            // when & then
            String response = mockMvc.perform(get("/rooms/check-joinCode").param("joinCode", joinCode))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.exist").value(true))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            JoinCodeExistResponse joinCodeExistResponse = objectMapper.readValue(response, JoinCodeExistResponse.class);
            assertThat(joinCodeExistResponse.exist()).isTrue();
        }

        @Test
        void 존재하지_않는_방_코드_확인_시_false를_반환한다() throws Exception {
            // when & then
            String response = mockMvc.perform(get("/rooms/check-joinCode").param("joinCode", INVALID_JOIN_CODE))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.exist").value(false))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            JoinCodeExistResponse joinCodeExistResponse = objectMapper.readValue(response, JoinCodeExistResponse.class);
            assertThat(joinCodeExistResponse.exist()).isFalse();
        }
    }

    @Nested
    @DisplayName("게스트 이름 중복 확인 테스트")
    class CheckGuestNameTest {

        @Test
        void 중복되지_않는_게스트_이름_확인_시_false를_반환한다() throws Exception {
            // given - 방 생성
            RoomEnterRequest request = new RoomEnterRequest("호스트");

            String createResponse = mockMvc.perform(post("/rooms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            RoomCreateResponse roomCreateResponse = objectMapper.readValue(createResponse, RoomCreateResponse.class);
            String joinCode = roomCreateResponse.joinCode();

            // when & then
            String response = mockMvc.perform(get("/rooms/check-guestName")
                            .param("joinCode", joinCode)
                            .param("guestName", "게스트"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.exist").value(false))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            GuestNameExistResponse guestNameExistResponse =
                    objectMapper.readValue(response, GuestNameExistResponse.class);
            assertThat(guestNameExistResponse.exist()).isFalse();
        }

        @Test
        void 중복되는_게스트_이름_확인_시_true를_반환한다() throws Exception {
            // given - 방 생성
            RoomEnterRequest request = new RoomEnterRequest("호스트");

            String createResponse = mockMvc.perform(post("/rooms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            RoomCreateResponse roomCreateResponse = objectMapper.readValue(createResponse, RoomCreateResponse.class);
            String joinCode = roomCreateResponse.joinCode();

            // when & then - 동일한 이름으로 중복 확인
            String response = mockMvc.perform(get("/rooms/check-guestName")
                            .param("joinCode", joinCode)
                            .param("guestName", "호스트"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.exist").value(true))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            GuestNameExistResponse guestNameExistResponse =
                    objectMapper.readValue(response, GuestNameExistResponse.class);
            assertThat(guestNameExistResponse.exist()).isTrue();
        }
    }

    @Nested
    @DisplayName("미니게임 조회 테스트")
    class MiniGameTest {

        @Test
        void 전체_미니게임_목록을_조회할_수_있다() throws Exception {
            // when & then
            String response = mockMvc.perform(get("/rooms/minigames"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").isArray())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            List<MiniGameType> miniGameTypes = objectMapper.readValue(
                    response, objectMapper.getTypeFactory().constructCollectionType(List.class, MiniGameType.class));

            assertThat(miniGameTypes).isNotEmpty().contains(MiniGameType.CARD_GAME);
        }

        @Test
        void 특정_방의_선택된_미니게임_목록을_조회할_수_있다() throws Exception {
            // given
            Room 호스트_꾹이 = RoomFixture.호스트_꾹이();
            roomRepository.save(호스트_꾹이);
            Gamer host = Gamer.guest(호스트_꾹이.getHost().getName().value());
            gameSessionRepository.save(new GameSession(호스트_꾹이.getJoinCode(), host));
            String joinCode = 호스트_꾹이.getJoinCode().toString();

            // when & then
            String response = mockMvc.perform(get("/rooms/minigames/selected").param("joinCode", joinCode))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").isArray())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            List<MiniGameType> selectedGames = objectMapper.readValue(
                    response, objectMapper.getTypeFactory().constructCollectionType(List.class, MiniGameType.class));

            assertThat(selectedGames).isNotNull();
        }

        @Test
        void 존재하지_않는_방의_선택된_미니게임_조회_시_404_에러를_반환한다() throws Exception {
            // when & then
            mockMvc.perform(get("/rooms/minigames/selected").param("joinCode", INVALID_JOIN_CODE))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    @DisplayName("랜덤 닉네임 생성 테스트")
    class RandomNicknameTest {

        @Test
        void joinCode_없이_요청하면_호스트용_닉네임을_반환한다() throws Exception {
            mockMvc.perform(get("/rooms/nickname/random"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nickname").exists());
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "   "})
        void joinCode가_빈값이거나_공백이면_호스트용_닉네임을_반환한다(String blankJoinCode) throws Exception {
            mockMvc.perform(get("/rooms/nickname/random").param("joinCode", blankJoinCode))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nickname").exists());
        }

        @Test
        void 유효한_joinCode로_요청하면_방_내_중복_없는_닉네임을_반환한다() throws Exception {
            // given
            RoomEnterRequest request = new RoomEnterRequest("호스트");
            String createResponse = mockMvc.perform(post("/rooms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            String joinCode = objectMapper
                    .readValue(createResponse, RoomCreateResponse.class)
                    .joinCode();

            // when & then
            mockMvc.perform(get("/rooms/nickname/random").param("joinCode", joinCode))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nickname").exists());
        }
    }

    @Nested
    @DisplayName("가중치 설정 테스트")
    class 가중치_설정_테스트 {

        private String createRoomAndGetJoinCode(String hostName) throws Exception {
            RoomEnterRequest request = new RoomEnterRequest(hostName);
            String response = mockMvc.perform(post("/rooms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            return objectMapper.readValue(response, RoomCreateResponse.class).joinCode();
        }

        @Test
        void 호스트가_유효한_가중치로_요청하면_204를_반환한다() throws Exception {
            // given
            String joinCode = createRoomAndGetJoinCode("호스트");
            UpdateRoomSettingsRequest request = new UpdateRoomSettingsRequest("호스트", 0.5);

            // when & then
            mockMvc.perform(patch("/rooms/{joinCode}/settings", joinCode)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isNoContent());
        }

        @Test
        void 비호스트가_요청하면_403을_반환한다() throws Exception {
            // given
            String joinCode = createRoomAndGetJoinCode("호스트");
            UpdateRoomSettingsRequest request = new UpdateRoomSettingsRequest("게스트", 0.5);

            // when & then
            mockMvc.perform(patch("/rooms/{joinCode}/settings", joinCode)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isForbidden());
        }

        @Test
        void 존재하지_않는_방에_요청하면_404를_반환한다() throws Exception {
            // given
            UpdateRoomSettingsRequest request = new UpdateRoomSettingsRequest("호스트", 0.5);

            // when & then
            mockMvc.perform(patch("/rooms/{joinCode}/settings", INVALID_JOIN_CODE)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isNotFound());
        }

        @Test
        void hostName이_빈값이면_400을_반환한다() throws Exception {
            // given
            String joinCode = createRoomAndGetJoinCode("호스트");
            UpdateRoomSettingsRequest request = new UpdateRoomSettingsRequest("", 0.5);

            // when & then
            mockMvc.perform(patch("/rooms/{joinCode}/settings", joinCode)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest());
        }

        @ParameterizedTest
        @ValueSource(doubles = {0.0, 0.09})
        void 가중치가_0_1_미만이면_400을_반환한다(double invalidWeight) throws Exception {
            // given
            String joinCode = createRoomAndGetJoinCode("호스트");
            UpdateRoomSettingsRequest request = new UpdateRoomSettingsRequest("호스트", invalidWeight);

            // when & then
            mockMvc.perform(patch("/rooms/{joinCode}/settings", joinCode)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest());
        }

        @ParameterizedTest
        @ValueSource(doubles = {0.91, 1.0})
        void 가중치가_0_9_초과이면_400을_반환한다(double invalidWeight) throws Exception {
            // given
            String joinCode = createRoomAndGetJoinCode("호스트");
            UpdateRoomSettingsRequest request = new UpdateRoomSettingsRequest("호스트", invalidWeight);

            // when & then
            mockMvc.perform(patch("/rooms/{joinCode}/settings", joinCode)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void READY_상태가_아닌_방에_요청하면_409를_반환한다() throws Exception {
            // given
            String joinCode = createRoomAndGetJoinCode("호스트");
            Room room = roomRepository.findByJoinCode(new JoinCode(joinCode)).orElseThrow();
            ReflectionTestUtils.setField(room, "roomState", RoomState.PLAYING);
            roomRepository.save(room);

            UpdateRoomSettingsRequest request = new UpdateRoomSettingsRequest("호스트", 0.5);

            // when & then
            mockMvc.perform(patch("/rooms/{joinCode}/settings", joinCode)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isConflict());
        }
    }

    @Nested
    @DisplayName("플레이어 목록 조회 테스트")
    class GetPlayersTest {

        @Test
        void 방의_플레이어_목록을_colorIndex와_함께_조회한다() throws Exception {
            // given
            Room 호스트_꾹이 = RoomFixture.호스트_꾹이();
            roomRepository.save(호스트_꾹이);
            String joinCode = 호스트_꾹이.getJoinCode().toString();

            // when
            String response = mockMvc.perform(get("/rooms/{joinCode}/players", joinCode))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").isArray())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();

            List<PlayerResponse> players = objectMapper.readValue(
                    response, objectMapper.getTypeFactory().constructCollectionType(List.class, PlayerResponse.class));

            // then - 로비와 같은 명단·색(colorIndex)이 그대로 내려온다
            assertThat(players)
                    .extracting(PlayerResponse::playerName, PlayerResponse::colorIndex)
                    .containsExactlyElementsOf(호스트_꾹이.getPlayers().stream()
                            .map(player -> tuple(player.getName().value(), player.getColorIndex()))
                            .toList());
        }

        @Test
        void 존재하지_않는_방의_플레이어_목록_조회_시_404_에러를_반환한다() throws Exception {
            // when & then
            mockMvc.perform(get("/rooms/{joinCode}/players", INVALID_JOIN_CODE)).andExpect(status().isNotFound());
        }
    }

    @Test
    void 현재_남은_게임을_조회한다() throws Exception {
        // given
        Room 호스트_꾹이 = RoomFixture.호스트_꾹이();
        roomRepository.save(호스트_꾹이);

        // 게임 대기열은 GameSession이 소유한다(ADR-0025)
        Gamer host = Gamer.guest(호스트_꾹이.getHost().getName().value());
        GameSession session = new GameSession(호스트_꾹이.getJoinCode(), host);
        session.replaceGames(host, List.of(new CardGame(new CardGameRandomDeckGenerator(), 0), new RacingGame()));
        gameSessionRepository.save(session);

        // when
        var remainingMiniGamesResponse = objectMapper.readValue(
                mockMvc.perform((get("/rooms/{joinCode}/miniGames/remaining", 호스트_꾹이.getJoinCode())
                                .contentType(MediaType.APPLICATION_JSON)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                RemainingMiniGameResponse.class);

        // then
        assertThat(remainingMiniGamesResponse.remaining()).containsExactly("CARD_GAME", "RACING_GAME");
    }
}
