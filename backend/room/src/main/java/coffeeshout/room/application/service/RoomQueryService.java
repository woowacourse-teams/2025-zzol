package coffeeshout.room.application.service;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.global.exception.custom.BusinessException;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.player.Player;
import coffeeshout.room.domain.repository.RoomRepository;
import java.util.List;
import java.util.Optional;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class RoomQueryService {

    private final RoomRepository roomRepository;
    private final RoomAdoptionService roomAdoptionService;

    public Room getByJoinCode(@NonNull JoinCode joinCode) {
        return find(joinCode).orElseThrow(() -> new BusinessException(GlobalErrorCode.NOT_EXIST, "방이 존재하지 않습니다."));
    }

    public boolean existsByJoinCode(@NonNull JoinCode joinCode) {
        return find(joinCode).isPresent();
    }

    public Optional<Room> findByJoinCode(@NonNull JoinCode joinCode) {
        return find(joinCode);
    }

    private Optional<Room> find(JoinCode joinCode) {
        return roomRepository.findByJoinCode(joinCode).or(() -> roomAdoptionService.adoptOrView(joinCode));
    }

    public List<Player> getPlayers(@NonNull JoinCode joinCode) {
        final Room room = getByJoinCode(joinCode);
        return List.copyOf(room.getPlayers());
    }

    public boolean existsPlayer(
            @NonNull JoinCode joinCode, @NonNull coffeeshout.room.domain.player.PlayerName playerName) {
        return find(joinCode)
                .map(room -> room.getPlayers().stream().anyMatch(player -> player.sameName(playerName)))
                .orElse(false);
    }
}
