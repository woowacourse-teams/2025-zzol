package coffeeshout.global.redis;

/**
 * 방마다 지금 소유자의 토큰을 담는 Hash의 키다. 소유 등록과 알림 차단이 서로 다른 모듈의 Lua에서 같은 키를 읽는다.
 */
public final class RoomOwnerKey {

    public static final String VALUE = "rooms:owner";

    private RoomOwnerKey() {}
}
