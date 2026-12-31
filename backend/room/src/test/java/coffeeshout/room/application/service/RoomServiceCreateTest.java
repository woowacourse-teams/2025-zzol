package coffeeshout.room.application.service;

import static coffeeshout.support.ExceptionAssertions.assertCoffeeShoutException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.room.application.port.RoomEntityRepository;
import coffeeshout.room.domain.service.JoinCodeGenerator;
import coffeeshout.room.domain.service.PlayerNameValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RoomServiceCreateTest {

    @Mock
    private PlayerNameValidator playerNameValidator;

    @Mock
    private JoinCodeGenerator joinCodeGenerator;

    @Mock
    private RoomOwnership roomOwnership;

    @Mock
    private RoomEntityRepository roomEntityRepository;

    @InjectMocks
    private RoomService roomService;

    @Test
    void 이미_소유자가_있는_참여_코드가_뽑히면_아무것도_남기지_않고_실패한다() {
        // given
        given(joinCodeGenerator.generate()).willReturn(new JoinCode("ABCD"));
        given(roomOwnership.claim("ABCD")).willReturn(false);

        // when
        assertCoffeeShoutException(() -> roomService.createRoom("호스트"), GlobalErrorCode.INTERNAL_SERVER_ERROR);

        // then
        then(roomEntityRepository).should(never()).save(any());
        then(roomOwnership).should(never()).release(anyString());
    }
}
