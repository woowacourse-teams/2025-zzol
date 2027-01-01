package coffeeshout.room.application.service;

import coffeeshout.gamecommon.JoinCode;
import coffeeshout.gamecommon.RoomLifecycleEvent;
import coffeeshout.global.exception.GlobalErrorCode;
import coffeeshout.global.exception.custom.SystemException;
import coffeeshout.global.ownership.RoomOwnership;
import coffeeshout.global.redis.BaseEvent;
import coffeeshout.global.redis.room.RoomEventStream;
import coffeeshout.global.redis.room.RoomEventSubscriber;
import coffeeshout.global.redis.stream.StreamPublisher;
import coffeeshout.room.application.port.RoomEntityRepository;
import coffeeshout.room.config.RouletteProperties;
import coffeeshout.room.domain.QrCode;
import coffeeshout.room.domain.Room;
import coffeeshout.room.domain.RoomState;
import coffeeshout.room.domain.event.PlayerListUpdateEvent;
import coffeeshout.room.domain.event.PlayerReadyEvent;
import coffeeshout.room.domain.event.QrCodeStatusEvent;
import coffeeshout.room.domain.event.RoomJoinEvent;
import coffeeshout.room.domain.event.RouletteShowEvent;
import coffeeshout.room.domain.event.RouletteShownEvent;
import coffeeshout.room.domain.event.RouletteSpinEvent;
import coffeeshout.room.domain.event.RouletteWinnerEvent;
import coffeeshout.room.domain.player.PlayerName;
import coffeeshout.room.domain.player.Winner;
import coffeeshout.room.domain.roulette.Roulette;
import coffeeshout.room.domain.roulette.RoulettePicker;
import coffeeshout.room.domain.service.JoinCodeGenerator;
import coffeeshout.room.domain.service.PlayerNameGenerator;
import coffeeshout.room.domain.service.PlayerNameValidator;
import coffeeshout.room.infra.auth.RoomSessionTokenService;
import coffeeshout.room.infra.messaging.RoomEventWaitManager;
import coffeeshout.room.infra.messaging.RoomStreamKey;
import coffeeshout.room.infra.persistence.RoomEntity;
import coffeeshout.room.ui.response.ProbabilityResponse;
import coffeeshout.room.ui.response.QrCodeStatusResponse;
import coffeeshout.user.application.service.UserProfileService;
import coffeeshout.user.domain.AuthenticatedUser;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class RoomService {

    private final RouletteProperties rouletteProperties;
    private final RoomQueryService roomQueryService;
    private final RoomCommandService roomCommandService;
    private final DelayedRoomRemovalService delayedRoomRemovalService;
    private final QrCodeService qrCodeService;
    private final PlayerNameValidator playerNameValidator;
    private final PlayerNameGenerator playerNameGenerator;
    private final JoinCodeGenerator joinCodeGenerator;
    private final RoomEventWaitManager roomEventWaitManager;
    private final RoomEntityRepository roomEntityRepository;
    private final RoulettePersistenceService roulettePersistenceService;
    private final RouletteService rouletteService;
    private final RoomOwnership roomOwnership;
    private final RoomEventSubscriber roomEventSubscriber;
    private final StreamPublisher streamPublisher;
    private final ApplicationEventPublisher eventPublisher;
    private final UserProfileService userProfileService;
    private final RoomSessionTokenService roomSessionTokenService;

    @Value("${room.event.timeout:PT5S}")
    private Duration eventTimeout;

    public RoomCreateResult createRoom(String hostName) {
        playerNameValidator.validate(new PlayerName(hostName));
        final Room room = doCreateRoom(hostName, null);
        final String token = roomSessionTokenService.issue(room.getJoinCode().getValue(), hostName, null);
        return new RoomCreateResult(room, token);
    }

    public RoomCreateResult createRoom(AuthenticatedUser authUser) {
        final String nickname =
                userProfileService.findById(authUser.userId()).getNickname().value();
        final Room room = doCreateRoom(nickname, authUser.userId());
        final String token = roomSessionTokenService.issue(room.getJoinCode().getValue(), nickname, authUser.userId());
        return new RoomCreateResult(room, token);
    }

    private Room doCreateRoom(String resolvedName, Long userId) {
        final JoinCode joinCode = joinCodeGenerator.generate();
        saveRoomEntity(joinCode.getValue());
        claimOwnership(joinCode);

        final BaseEvent event = new RoomLifecycleEvent.Created(resolvedName, joinCode.getValue());
        final Room room;
        try {
            room = roomCommandService.saveIfAbsentRoom(
                    joinCode, new PlayerName(resolvedName), userId, rouletteProperties.defaultAdjustmentWeight());
            streamPublisher.publish(RoomStreamKey.BROADCAST, event);
            eventPublisher.publishEvent(event);
            roomEventSubscriber.subscribe(joinCode.getValue(), RoomEventStream.FROM_START);
        } catch (RuntimeException e) {
            roomCommandService.delete(joinCode);
            roomOwnership.release(joinCode.getValue());
            throw e;
        }
        qrCodeService.generateQrCodeAsync(joinCode.getValue());

        log.info("방 생성 완료: eventId={}, joinCode={}, hostName={}", event.eventId(), joinCode.getValue(), resolvedName);
        return room;
    }

    private void claimOwnership(JoinCode joinCode) {
        if (!roomOwnership.claim(joinCode.getValue())) {
            throw new SystemException(
                    GlobalErrorCode.INTERNAL_SERVER_ERROR, "다른 인스턴스가 이미 소유한 방입니다: " + joinCode.getValue());
        }
    }

    public CompletableFuture<RoomEnterResult> enterRoomAsync(String joinCode, String guestName) {
        playerNameValidator.validate(new PlayerName(guestName));
        return doEnterRoomAsync(joinCode, guestName, null).thenApply(room -> {
            final String token = roomSessionTokenService.issue(joinCode, guestName, null);
            return new RoomEnterResult(room, guestName, token);
        });
    }

    public CompletableFuture<RoomEnterResult> enterRoomAsync(String joinCode, AuthenticatedUser authUser) {
        final String nickname =
                userProfileService.findById(authUser.userId()).getNickname().value();
        return doEnterRoomAsync(joinCode, nickname, authUser.userId()).thenApply(room -> {
            final String token = roomSessionTokenService.issue(joinCode, nickname, authUser.userId());
            return new RoomEnterResult(room, nickname, token);
        });
    }

    private CompletableFuture<Room> doEnterRoomAsync(String joinCode, String resolvedName, Long userId) {
        try {
            roomQueryService.getByJoinCode(new JoinCode(joinCode));
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }

        final RoomJoinEvent event = new RoomJoinEvent(joinCode, resolvedName, userId);
        return processEventAsync(
                event.eventId(),
                () -> streamPublisher.publish(RoomStreamKey.JOIN, event),
                "방 참가",
                String.format("joinCode=%s, playerName=%s", joinCode, resolvedName),
                room -> String.format("joinCode=%s, playerName=%s", joinCode, resolvedName));
    }

    public Winner pickRouletteWinner(String joinCode, String hostName) {
        final Room room = roomQueryService.getByJoinCode(new JoinCode(joinCode));
        return room.pickRouletteWinner(room.findPlayer(new PlayerName(hostName)), new Roulette(new RoulettePicker()));
    }

    public Winner pickRouletteWinnerIfOwned(String joinCode, String hostName) {
        if (!roomOwnership.owns(joinCode)) {
            return null;
        }
        return pickRouletteWinner(joinCode, hostName);
    }

    public String generateRandomNicknameForGuest(String joinCode) {
        final Room room = roomQueryService.getByJoinCode(new JoinCode(joinCode));
        final Set<String> existingNames = room.getPlayers().stream()
                .map(player -> player.getName().value())
                .collect(Collectors.toSet());
        return playerNameGenerator.generate(existingNames).value();
    }

    public String generateRandomNicknameForHost() {
        return playerNameGenerator.generate(Set.of()).value();
    }

    public boolean roomExists(String joinCode) {
        return roomQueryService.existsByJoinCode(new JoinCode(joinCode));
    }

    public boolean isGuestNameDuplicated(String joinCode, String guestName) {
        final Room room = roomQueryService.getByJoinCode(new JoinCode(joinCode));

        return room.hasDuplicatePlayerName(new PlayerName(guestName));
    }

    public List<ProbabilityResponse> getProbabilities(String joinCode) {
        final Room room = roomQueryService.getByJoinCode(new JoinCode(joinCode));
        return room.getPlayers().stream().map(ProbabilityResponse::from).toList();
    }

    public void updateAdjustmentWeight(String joinCode, String hostName, double adjustmentWeight) {
        roomCommandService.updateAdjustmentWeight(new JoinCode(joinCode), new PlayerName(hostName), adjustmentWeight);
    }

    public boolean isReadyState(String joinCode) {
        final Room room = roomQueryService.getByJoinCode(new JoinCode(joinCode));
        return room.isReadyState();
    }

    public QrCodeStatusResponse getQrCodeStatus(String joinCode) {
        final Room room = roomQueryService.getByJoinCode(new JoinCode(joinCode));
        final QrCode qrCode = room.getQrCode();

        final QrCodeStatusResponse response = new QrCodeStatusResponse(qrCode.getStatus(), qrCode.getUrl());

        log.debug("QR 코드 상태 반환: joinCode={}, status={}", joinCode, qrCode.getStatus());
        return response;
    }

    public void readyPlayer(PlayerReadyEvent event) {
        log.info(
                "JoinCode[{}] 플레이어 준비 상태 변경 이벤트 처리 - 플레이어: {}, 준비 상태: {}",
                event.joinCode(),
                event.playerName(),
                event.isReady());

        roomCommandService.readyPlayer(
                new JoinCode(event.joinCode()), new PlayerName(event.playerName()), event.isReady());

        eventPublisher.publishEvent(new PlayerListUpdateEvent(event.joinCode()));
    }

    public void handleQrCodeStatus(QrCodeStatusEvent event) {
        log.info(
                "QR 코드 완료 이벤트 수신: eventId={}, joinCode={}, status={}",
                event.eventId(),
                event.joinCode(),
                event.status());

        switch (event.status()) {
            case SUCCESS -> {
                log.info(
                        "QR 코드 완료 이벤트 처리 완료 (SUCCESS): eventId={}, joinCode={}, urlLength={}",
                        event.eventId(),
                        event.joinCode(),
                        event.qrCodeUrl() == null ? 0 : event.qrCodeUrl().length());
                roomCommandService.assignQrCode(new JoinCode(event.joinCode()), event.qrCodeUrl());
                eventPublisher.publishEvent(event);
            }
            case ERROR -> {
                log.info("QR 코드 완료 이벤트 처리 완료 (ERROR): eventId={}, joinCode={}", event.eventId(), event.joinCode());
                roomCommandService.assignQrCodeError(new JoinCode(event.joinCode()));
                eventPublisher.publishEvent(event);
            }
            default ->
                log.error(
                        "처리할 수 없는 QR 코드 상태: eventId={}, joinCode={}, status={}",
                        event.eventId(),
                        event.joinCode(),
                        event.status());
        }
    }

    public void scheduleRoomRemoval(RoomLifecycleEvent.Created event) {
        log.info("JoinCode[{}] 방 생성 이벤트 처리 - 호스트 이름: {}", event.joinCode(), event.hostName());

        delayedRoomRemovalService.scheduleRemoveRoom(new JoinCode(event.joinCode()));
    }

    public void joinRoom(RoomJoinEvent event) {
        log.info("JoinCode[{}] 게스트 방 입장 이벤트 처리 - 게스트 이름: {}", event.joinCode(), event.guestName());

        try {
            final Room room = roomCommandService.joinGuest(
                    new JoinCode(event.joinCode()), new PlayerName(event.guestName()), event.userId());

            roomEventWaitManager.notifySuccess(event.eventId(), room);
        } catch (Exception e) {
            roomEventWaitManager.notifyFailure(event.eventId(), e);
            throw e;
        }
    }

    public void showRoulette(RouletteShowEvent event) {
        log.info("JoinCode[{}] 룰렛 화면 표시 이벤트 처리", event.joinCode());

        final RoomState roomState = rouletteService.showRoulette(event.joinCode());

        roulettePersistenceService.saveRoomStatus(event);

        eventPublisher.publishEvent(new RouletteShownEvent(event.joinCode(), roomState));
    }

    public void spinRoulette(RouletteSpinEvent spinEvent) {
        if (!roomOwnership.isCurrentOwner(spinEvent.joinCode())) {
            log.warn(
                    "다른 인스턴스가 이어받은 방의 스핀 이벤트를 버립니다: joinCode={}, eventId={}",
                    spinEvent.joinCode(),
                    spinEvent.eventId());
            return;
        }
        final RouletteSpinEvent event = spinEvent.winner() != null
                ? spinEvent
                : spinEvent.withWinner(pickRouletteWinner(spinEvent.joinCode(), spinEvent.hostName()));
        final JoinCode joinCode = new JoinCode(event.joinCode());
        if (!roomCommandService.finishRoulette(joinCode)) {
            log.info("JoinCode[{}] 이미 끝난 룰렛이라 스핀 이벤트를 건너뜀: eventId={}", event.joinCode(), event.eventId());
            return;
        }
        log.info(
                "JoinCode[{}] 룰렛 스핀 이벤트 처리 - 당첨자: {}",
                event.joinCode(),
                event.winner().name().value());

        final Winner winner = event.winner();
        roulettePersistenceService.saveRouletteResult(event);

        eventPublisher.publishEvent(new RouletteWinnerEvent(event.joinCode(), winner));

        // 룰렛이 끝나면 방은 DONE이라 더 쓸 일이 없다. 생성 시 걸어 둔 최대 수명(scheduleRemoveRoom)까지
        // 기다리면 참가자가 그동안 방에 갇힌 것으로 판정된다 — scheduleRemoveFinishedRoom 주석 참고.
        delayedRoomRemovalService.scheduleRemoveFinishedRoom(joinCode);
    }

    private <T> CompletableFuture<T> processEventAsync(
            String eventId,
            Runnable eventPublisher,
            String operationName,
            String logParams,
            Function<T, String> successLogParams) {
        final CompletableFuture<T> future = roomEventWaitManager.registerWait(eventId);

        try {
            eventPublisher.run();
        } catch (Exception e) {
            log.error("{} 이벤트 발행 실패: eventId={}, {}", operationName, eventId, logParams, e);
            future.completeExceptionally(e);
            return future;
        }

        return future.orTimeout(eventTimeout.toMillis(), TimeUnit.MILLISECONDS).whenComplete((result, throwable) -> {
            if (throwable != null) {
                log.error("{} 비동기 처리 실패: eventId={}, {}", operationName, eventId, logParams, throwable);
                return;
            }
            log.info("{} 비동기 처리 완료: {}, eventId={}", operationName, successLogParams.apply(result), eventId);
        });
    }

    private void saveRoomEntity(String joinCodeValue) {
        final RoomEntity roomEntity = new RoomEntity(joinCodeValue);
        roomEntityRepository.save(roomEntity);
    }
}
